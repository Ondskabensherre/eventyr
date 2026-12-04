package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Area and melee library abilities: shockwave, ground_slam, whirlwind, slash_wave, tsunami, frost_nova, fire_ring,
 * poison_cloud, vortex, black_hole, quake, holy_smite, blood_nova.
 */
final class AreaAbilities {
    private AreaAbilities() {}

    static void register(AbilityModule m) {
        m.register("field_lance", dk.ondskabensherre.eventyr.mythic.FieldArts::lance);
        m.register("field_sweep", dk.ondskabensherre.eventyr.mythic.FieldArts::sweep);
        m.register("shockwave", AreaAbilities::shockwave);
        m.register("ground_slam", AreaAbilities::groundSlam);
        m.register("whirlwind", AreaAbilities::whirlwind);
        m.register("slash_wave", AreaAbilities::slashWave);
        m.register("tsunami", AreaAbilities::tsunami);
        m.register("frost_nova", AreaAbilities::frostNova);
        m.register("fire_ring", AreaAbilities::fireRing);
        m.register("poison_cloud", AreaAbilities::poisonCloud);
        m.register("vortex", AreaAbilities::vortex);
        m.register("black_hole", AreaAbilities::blackHole);
        m.register("quake", AreaAbilities::quake);
        m.register("holy_smite", AreaAbilities::holySmite);
        m.register("blood_nova", AreaAbilities::bloodNova);
    }

    /** True for triggers where an area ability should be centered on the caster rather than the aim point. */
    private static boolean selfCentered(AbilityContext ctx) {
        String t = ctx.trigger();
        return t == null || !(ctx.caster() instanceof Player) || t.equals("on_hurt") || t.equals("on_sneak") || t.equals("passive");
    }

    // ------------------------------------------------------------------ cinematic helpers

    /** Windup length: full for players, halved for mobs (bosses already telegraph their attacks). */
    private static int wind(AbilityContext ctx, int ticks) {
        return ctx.caster() instanceof Player ? ticks : Math.max(2, ticks / 2);
    }

    /**
     * Windup: 8 motes spiral in to {@code at} (re-read every tick so it can follow the caster) under a rising tone,
     * then {@code release} runs once. Silently stops if the caster dies or changes world first.
     */
    private static void charge(LivingEntity c, Supplier<Location> at, Color col, Particle accent, Sound tone, int ticks, Runnable release) {
        World w = c.getWorld();
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead() || !c.getWorld().equals(w)) return false;
            if (t >= ticks) {
                release.run();
                return false;
            }
            Location o = at.get();
            double k = t / (double) ticks;
            double r = 2.6 * (1 - k) + 0.35;
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4 + t * 0.45;
                Location l = o.clone().add(Math.cos(a) * r, Math.sin(a * 2 + t * 0.3) * r * 0.45, Math.sin(a) * r);
                Fx.dust(l, col, 0.9f + (float) k, 1, 0.01);
                if (accent != null && i % 2 == 0) Fx.p(l, accent, 1, 0.02, 0.01);
            }
            if (t % 2 == 0) Fx.sound(o, tone, 0.7f, 0.6f + (float) k * 1.2f);
            return true;
        }, null);
    }

    /** One bright colored flash (the impact frame). */
    private static void flash(Location l, Color col) {
        dk.ondskabensherre.eventyr.mythic.Cine.glint(l, col.asRGB());
    }

    /**
     * {@code n} tilted shards of {@code data} erupt from radius {@code r0} out to {@code r1}, rise, then shrink
     * and sink; all are removed after {@code life} ticks (or on disable).
     */
    private static void shards(Location o, BlockData data, int n, double r0, double r1, float size, int life) {
        List<BlockDisplay> list = new ArrayList<>();
        double off = Fx.rnd().nextDouble() * Math.PI;
        for (int i = 0; i < n; i++) {
            double a = off + Math.PI * 2 * i / n;
            list.add(Fx.blockDisplay(o.clone().add(Math.cos(a) * r0, 0, Math.sin(a) * r0), data, size));
        }
        Fx.loop(1, 1, t -> {
            double k = Math.min(1, t / (life * 0.35));
            double fade = t > life * 0.6 ? Math.max(0.05, (life - t) / (life * 0.4)) : 1;
            for (int i = 0; i < list.size(); i++) {
                BlockDisplay d = list.get(i);
                if (!d.isValid()) continue;
                double a = off + Math.PI * 2 * i / list.size();
                double out = r0 + (r1 - r0) * (1 - (1 - k) * (1 - k));
                double y = Math.sin(Math.PI * Math.min(1, t / (double) life)) * size * 0.8 - 0.15;
                d.teleport(o.clone().add(Math.cos(a) * out, y, Math.sin(a) * out));
                Quaternionf q = new Quaternionf().rotateAxis(0.55f + (i % 3) * 0.15f, (float) -Math.sin(a), 0f, (float) Math.cos(a))
                        .rotateY((float) a + i);
                Vector3f sc = new Vector3f(size * 0.75f, size * 1.35f, size * 0.75f).mul((float) fade);
                Fx.morph(d, Fx.pivot(q, sc), q, sc, 1);
            }
            return t < life;
        }, () -> list.forEach(Fx::kill));
    }

    /** Dust that drifts down after an impact for {@code ticks}. */
    private static void settle(Location o, BlockData ground, double radius, int ticks) {
        Fx.loop(2, 3, t -> {
            Fx.block(o.clone().add(0, 0.6, 0), ground, 4, radius * 0.4);
            Fx.p(o.clone().add(0, 0.3, 0), Particle.CLOUD, 2, radius * 0.35, 0.005);
            return t * 3 < ticks;
        }, null);
    }

    // ------------------------------------------------------------------ shockwave

    /**
     * A storm slam: the caster hops and gathers power (rising tone, spiralling motes), drives down, and the ground
     * erupts in an expanding ring with flying shards. Storm weapons also call 5 lightning strikes around the caster.
     */
    private static boolean shockwave(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6), dmg = ctx.num("damage", 8), up = ctx.num("knockup", 0.8);
        boolean storm = "storm".equals(Fx.elementOf(ctx));
        Color col = storm ? Color.fromRGB(0xBFE3FF) : Color.fromRGB(0xE8DCC8);
        int ticks = wind(ctx, 10);
        if (c instanceof Player && c.isOnGround()) c.setVelocity(c.getVelocity().setY(0.42));
        Fx.sound(c.getLocation(), Sound.ITEM_MACE_SMASH_AIR, 0.9f, 0.6f);
        if (storm) Fx.sound(c.getLocation(), Sound.ITEM_TRIDENT_THUNDER, 0.6f, 1.4f);
        charge(c, () -> Fx.center(c), col, storm ? Particle.ELECTRIC_SPARK : Particle.CLOUD,
                storm ? Sound.ENTITY_BREEZE_CHARGE : Sound.BLOCK_AMETHYST_BLOCK_CHIME, ticks, () -> {
            if (!c.isOnGround()) {
                c.setVelocity(new Vector(0, -1.4, 0));
                Passives.safeFall(c, 30);
            }
            shockImpact(c, Fx.ground(c.getLocation()), radius, dmg, up, storm, col);
        });
        return true;
    }

    private static void shockImpact(LivingEntity c, Location o, double radius, double dmg, double up, boolean storm, Color col) {
        BlockData ground = Fx.groundData(o);
        World w = o.getWorld();
        flash(o.clone().add(0, 1, 0), storm ? Color.fromRGB(0xD8EEFF) : Color.WHITE);
        Fx.p(o.clone().add(0, 0.4, 0), Particle.EXPLOSION, 2, 0.6, 0);
        Fx.block(o.clone().add(0, 0.3, 0), ground, 28, radius * 0.3);
        Fx.sound(o, Sound.ITEM_MACE_SMASH_GROUND_HEAVY, 1.4f, 0.6f);
        Fx.sound(o, Sound.ENTITY_GENERIC_EXPLODE, 1.1f, 0.6f);
        Fx.sound(o, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1f, 0.6f);
        if (storm) {
            Fx.sound(o, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.9f, 0.8f);
            Fx.sound(o, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.1f, 0.6f);
            double off = Fx.rnd().nextDouble() * Math.PI * 2;
            for (int i = 0; i < 5; i++) {
                double a = off + Math.PI * 2 * i / 5, r = radius * (0.55 + Fx.rnd().nextDouble() * 0.3);
                Location at = Fx.ground(o.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r));
                Fx.later(i, () -> {
                    if (!at.isChunkLoaded()) return;
                    w.strikeLightningEffect(at);
                    Fx.arc(o.clone().add(0, 1, 0), at.clone().add(0, 0.5, 0), col);
                    Fx.p(at.clone().add(0, 0.3, 0), Particle.ELECTRIC_SPARK, 14, 0.4, 0.3);
                });
            }
        }
        shards(o, ground, 6, 1.0, Math.max(2.5, radius * 0.6), 0.75f, 14);
        List<BlockDisplay> lip = new ArrayList<>();
        for (int i = 0; i < SHOCK_LIP; i++) lip.add(Fx.blockDisplay(o, ground, 0.01f));
        List<BlockDisplay> cracks = new ArrayList<>();
        double coff = Fx.rnd().nextDouble() * Math.PI * 2;
        for (int i = 0; i < 5; i++) cracks.add(crack(o.clone().add(0, 0.01, 0), coff + Math.PI * 2 * i / 5 + (Fx.rnd().nextDouble() - 0.5) * 0.5,
                (float) (radius * (0.45 + Fx.rnd().nextDouble() * 0.3)), 0.16f, false, storm ? col : null));
        Fx.sound(o, Sound.ITEM_TRIDENT_RIPTIDE_3, 0.9f, 0.6f);
        Fx.sound(o, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1f, 0.5f);
        Set<UUID> hit = new HashSet<>();
        int steps = 8;
        Fx.loop(0, 1, t -> {
            double r = 0.8 + (radius - 0.8) * (t + 1) / steps;
            Fx.ring(o.clone().add(0, 0.15, 0), r, Math.min(56, (int) (r * 6)), l -> Fx.block(l, ground, 1, 0.05));
            Fx.ring(o.clone().add(0, 0.35, 0), r, Math.min(24, (int) (r * 3)), l -> Fx.p(l, Particle.CLOUD, 1, 0.05, 0.03));
            if (storm) Fx.ring(o.clone().add(0, 0.5, 0), r, Math.min(16, (int) (r * 2)), l -> Fx.p(l, Particle.ELECTRIC_SPARK, 1, 0.05, 0.05));
            if (t == 3) Fx.sound(o, Sound.ENTITY_BREEZE_WIND_BURST, 1f, 0.6f);
            if (t == 1) Fx.sound(o, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.9f, 0.5f);
            if (t == 5) Fx.sound(o, Sound.ENTITY_BREEZE_WHIRL, 0.8f, 0.7f);
            layLip(lip, o, r, (t + 1) / (double) steps);
            for (LivingEntity v : Fx.near(c, o, r + 0.8)) {
                if (!hit.add(v.getUniqueId())) continue;
                Damage.deal(c, v, dmg);
                Damage.knock(v, o, 0.6, up);
                Fx.p(Fx.center(v), Particle.CRIT, 8, 0.3, 0.2);
                if (storm) Fx.elementHit(c, v, "storm");
            }
            return t + 1 < steps;
        }, () -> {
            fadeOut(lip, 4);
            fadeOut(cracks, 16);
            settle(o, ground, radius, 18);
        });
    }

    /** Ground slabs in the shockwave's rolling lip. */
    private static final int SHOCK_LIP = 12;

    /**
     * The shockwave's lip: {@value #SHOCK_LIP} slabs of the ground block ride the ring at radius {@code r}, tilted
     * outward like a rolling wave of earth; they rise early and flatten as the ring reaches its edge ({@code k} 0..1).
     */
    private static void layLip(List<BlockDisplay> lip, Location o, double r, double k) {
        int n = lip.size();
        float h = (float) (0.15 + 0.85 * Math.sin(Math.PI * Math.min(1, k * 1.15)));
        float w = (float) Math.min(2.2, Math.PI * 2 * r / n * 0.9);
        for (int i = 0; i < n; i++) {
            BlockDisplay d = lip.get(i);
            if (!d.isValid()) continue;
            double a = Math.PI * 2 * i / n;
            Quaternionf q = new Quaternionf().rotateY((float) (-a - Math.PI / 2)).rotateX(-0.45f);
            Vector3f sc = new Vector3f(Math.max(0.01f, w), Math.max(0.01f, h * 0.9f), 0.35f);
            d.teleport(o.clone().add(Math.cos(a) * r, h * 0.3 - 0.1, Math.sin(a) * r));
            Fx.morph(d, Fx.pivot(q, sc), q, sc, 1);
        }
    }

    // ------------------------------------------------------------------ ground slam

    /** On the ground: a short hop while power gathers, then the slam. In the air: a dive that lands as the slam. */
    private static boolean groundSlam(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 5), dmg = ctx.num("damage", 12);
        if (c.isOnGround()) {
            int ticks = wind(ctx, 8);
            if (c instanceof Player) c.setVelocity(c.getVelocity().setY(0.38));
            Fx.sound(c.getLocation(), Sound.ITEM_MACE_SMASH_AIR, 0.9f, 0.7f);
            charge(c, () -> Fx.center(c), Color.fromRGB(0xD8C8A8), Particle.CLOUD, Sound.ENTITY_BREEZE_CHARGE, ticks, () -> {
                if (!c.isOnGround()) {
                    c.setVelocity(new Vector(0, -1.4, 0));
                    Passives.safeFall(c, 30);
                }
                slamImpact(c, radius, dmg, 1);
            });
            return true;
        }
        float startFall = c.getFallDistance();
        double startY = c.getLocation().getY();
        c.setVelocity(new Vector(0, -1.6, 0));
        Passives.safeFall(c, 80);
        Fx.sound(c.getLocation(), Sound.ITEM_MACE_SMASH_AIR, 1f, 0.8f);
        Fx.sound(c.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_3, 0.7f, 0.7f);
        Fx.loop(1, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Fx.p(c.getLocation(), Particle.CLOUD, 3, 0.25, 0.01);
            Fx.ring(c.getLocation().add(0, 0.6, 0), 0.7, 6, l -> Fx.p(l, Particle.SWEEP_ATTACK, 1, 0, 0));
            if (!c.isOnGround() && t < 40) {
                c.setVelocity(new Vector(0, Math.min(c.getVelocity().getY(), -1.2), 0));
                return true;
            }
            double fell = startFall + Math.max(0, startY - c.getLocation().getY());
            slamImpact(c, radius, dmg, Math.min(2.0, 1 + fell * 0.08));
            return false;
        }, null);
        return true;
    }

    private static void slamImpact(LivingEntity c, double radius, double dmg, double mult) {
        Location o = c.getLocation();
        BlockData ground = Fx.groundData(o);
        double r = radius * Math.min(1.4, mult);
        flash(o.clone().add(0, 0.8, 0), Color.WHITE);
        Fx.sound(o, mult > 1.2 ? Sound.ITEM_MACE_SMASH_GROUND_HEAVY : Sound.ITEM_MACE_SMASH_GROUND, 1.3f, 0.7f);
        Fx.sound(o, Sound.ENTITY_GENERIC_EXPLODE, 0.9f, 0.7f);
        Fx.sound(o, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 1f, 0.7f);
        Fx.block(o.clone().add(0, 0.2, 0), ground, 50, r * 0.45);
        Fx.p(o.clone().add(0, 0.3, 0), Particle.EXPLOSION, 2, 0.4, 0);
        List<BlockDisplay> debris = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            double a = Math.PI * 2 * i / 6 + Fx.rnd().nextDouble() * 0.5;
            BlockDisplay d = Fx.blockDisplay(o.clone().add(Math.cos(a) * 0.8, 0.2, Math.sin(a) * 0.8), ground, 0.45f);
            debris.add(d);
        }
        Fx.loop(1, 1, t -> {
            for (int i = 0; i < debris.size(); i++) {
                BlockDisplay d = debris.get(i);
                if (!d.isValid()) continue;
                double a = Math.PI * 2 * i / debris.size();
                double out = 0.8 + t * 0.35, y = 0.2 + t * 0.55 - t * t * 0.07;
                d.teleport(o.clone().add(Math.cos(a) * out, Math.max(0.1, y), Math.sin(a) * out));
                Quaternionf q = new Quaternionf().rotateXYZ(t * 0.5f, i, t * 0.3f);
                Fx.morph(d, Fx.pivot(q, new Vector3f(0.45f)), q, new Vector3f(0.45f), 1);
            }
            return t < 12;
        }, () -> debris.forEach(Fx::kill));
        shards(o, ground, 8, 0.9, Math.max(2, r * 0.5), 0.7f, 12);
        Fx.loop(0, 1, t -> {
            double rr = 0.6 + (r - 0.6) * (t + 1) / 4.0;
            Fx.ring(o.clone().add(0, 0.2, 0), rr, Math.min(48, (int) (rr * 7)), l -> Fx.p(l, Particle.CLOUD, 1, 0.05, 0.03));
            return t < 3;
        }, () -> settle(o, ground, r, 15));
        for (LivingEntity v : Fx.near(c, o, r)) {
            double f = Math.max(0.5, 1 - v.getLocation().distance(o) / (r + 1));
            Damage.deal(c, v, dmg * mult * f);
            Damage.knock(v, o, 0.7 * f + 0.2, 0.5 * f + 0.2);
            Fx.p(Fx.center(v), Particle.CRIT, 8, 0.3, 0.2);
        }
    }

    // ------------------------------------------------------------------ whirlwind

    private static boolean whirlwind(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 3.5), dmg = ctx.num("damage", 4);
        int duration = (int) ctx.num("duration", 40);
        Fx.sound(c.getLocation(), Sound.ENTITY_BREEZE_WHIRL, 1f, 0.8f);
        Fx.loop(0, 1, t -> {
            if (!c.isValid() || c.isDead()) return false;
            Location o = c.getLocation().add(0, 1, 0);
            for (int arm = 0; arm < 3; arm++) {
                double a = t * 0.7 + arm * Math.PI * 2 / 3;
                for (double r = 1; r <= radius; r += 0.8) {
                    Location l = o.clone().add(Math.cos(a - r * 0.15) * r, Math.sin(t * 0.3 + r) * 0.2, Math.sin(a - r * 0.15) * r);
                    Fx.dust(l, Color.fromRGB(0xDDE6F0), 1.0f, 1, 0.02);
                }
                if (t % 2 == 0) Fx.p(o.clone().add(Math.cos(a) * radius * 0.7, 0, Math.sin(a) * radius * 0.7), Particle.SWEEP_ATTACK, 1, 0, 0);
            }
            if (t % 5 == 0) Fx.sound(o, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 0.8f + (float) Fx.rnd().nextDouble() * 0.5f);
            if (t % 10 == 0) {
                for (LivingEntity v : Fx.near(c, o, radius + 0.5)) {
                    Damage.deal(c, v, dmg);
                    Vector tan = v.getLocation().toVector().subtract(o.toVector()).setY(0);
                    if (tan.lengthSquared() > 1e-4) v.setVelocity(v.getVelocity().add(new Vector(-tan.getZ(), 0, tan.getX()).normalize().multiply(0.3).setY(0.15)));
                }
            }
            return t < duration;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ slash wave

    /** The blade gathers light for a moment, then a thick crescent races down the aim line and bursts on what it hits. */
    private static boolean slashWave(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        String el = Fx.elementOf(ctx);
        Color col = ctx.def() != null && "astraeons_verdict".equals(ctx.def().id)
                ? Color.fromRGB(0xFFD25A) : el.equals("none") ? Color.fromRGB(0xE6F4FF) : Fx.element(el).color();
        Particle accent = el.equals("none") || Fx.element(el).trail() == Particle.FALLING_DUST ? Particle.END_ROD : Fx.element(el).trail();
        Fx.sound(c.getLocation(), Sound.ITEM_TRIDENT_RIPTIDE_2, 0.5f, 1.8f);
        charge(c, () -> c.getEyeLocation().subtract(0, 0.45, 0).add(Fx.dir(ctx).multiply(0.9)), col, accent,
                Sound.BLOCK_AMETHYST_BLOCK_CHIME, wind(ctx, 5), () -> releaseSlash(ctx, el, col));
        return true;
    }

    private static void releaseSlash(AbilityContext ctx, String el, Color col) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        double dmg = ctx.num("damage", 10), range = ctx.num("range", 18), width = ctx.num("width", 2.5);
        Vector dir = Fx.dir(ctx);
        dir.setY(Math.max(-0.4, Math.min(0.4, dir.getY()))).normalize();
        Vector right = dir.clone().crossProduct(new Vector(0, 1, 0));
        if (right.lengthSquared() < 1e-4) right = new Vector(1, 0, 0);
        Vector side = right.normalize();
        Vector lift = side.clone().crossProduct(dir).normalize();
        Location pos = c.getEyeLocation().subtract(0, 0.45, 0).add(dir.clone().multiply(0.8));
        boolean mythic = ctx.def() != null && ctx.def().isMythic();
        Set<UUID> hit = new HashSet<>();
        double speed = 1.3;
        double[] travelled = {0};
        if (mythic) dk.ondskabensherre.eventyr.mythic.Cine.glint(pos, col.asRGB()); else flash(pos, col);
        Fx.p(pos, Particle.SWEEP_ATTACK, 3, 0.6, 0);
        Fx.sound(pos, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 1.2f, 0.5f);
        Fx.sound(pos, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.8f, 1.3f);
        Fx.sound(pos, Sound.ITEM_TRIDENT_RIPTIDE_2, 0.8f, 1.4f);
        Fx.sound(pos, Sound.ENTITY_BREEZE_WIND_BURST, 0.7f, 1.3f);
        Fx.sound(pos, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.6f, 0.7f);
        if (!el.equals("none")) Fx.sound(pos, Fx.element(el).cast(), 0.7f, 1.2f);
        List<BlockDisplay> blade = mythic ? new ArrayList<>() : crescent(pos, el, col);
        List<BlockDisplay> cracks = new ArrayList<>();
        Fx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> pos, t -> {
            if (!pos.isChunkLoaded()) return false;
            for (double x = -width; x <= width; x += 0.3) {
                double bow = (1 - (x / width) * (x / width)) * 0.7;
                Location l = pos.clone().add(side.clone().multiply(x)).add(dir.clone().multiply(bow));
                if (mythic) {
                    Fx.dust(l.clone().add(lift.clone().multiply(-0.06)), Color.fromRGB(0x28202A), 1.0f, 1, 0);
                    Fx.dust(l, col, 0.6f, 1, 0);
                } else {
                    Fx.dust(l, col, 1.5f, 1, 0.02);
                    if (Math.abs(x) < width * 0.7) Fx.dust(l.clone().add(lift.clone().multiply(0.22)), Color.WHITE, 0.8f, 1, 0.01);
                }
            }
            layCrescent(blade, pos, dir, side, lift, width, Math.min(1, 0.45 + t * 0.2));
            Fx.p(pos, Particle.SWEEP_ATTACK, 2, width * 0.3, 0.1, width * 0.3, 0);
            if (t % 2 == 0) Fx.p(pos, Particle.END_ROD, 2, width * 0.3, 0.1, width * 0.3, 0.01);
            if (!el.equals("none") && t % 2 == 0) Fx.trail(pos, el);
            if (t % 4 == 2) Fx.sound(pos, Sound.ENTITY_BREEZE_WHIRL, 0.6f, 1.6f - Math.min(0.8f, t * 0.04f));
            if (!mythic) crackUnder(pos, dir, t, cracks, el);
            else if (t % 3 == 0) Fx.dust(pos.clone().add(0, -0.9, 0), col, 0.5f, 2, 0.2);
            for (LivingEntity v : Fx.near(c, pos, width + 1)) {
                if (hit.contains(v.getUniqueId())) continue;
                Vector to = Fx.center(v).toVector().subtract(pos.toVector());
                if (Math.abs(to.dot(dir)) > 1.4 || Math.abs(to.dot(side)) > width + v.getWidth() / 2) continue;
                hit.add(v.getUniqueId());
                damageHit.accept(v, dmg);
                Fx.elementHit(c, v, el);
                Damage.knock(v, pos.clone().subtract(dir), 0.5, 0.2);
                if (mythic) dk.ondskabensherre.eventyr.mythic.Cine.glint(Fx.center(v), col.asRGB()); else flash(Fx.center(v), col);
                Fx.p(Fx.center(v), Particle.CRIT, 12, 0.3, 0.25);
                Fx.dust(Fx.center(v), col, 1.8f, 6, 0.3);
                Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.9f, 1.0f);
                Fx.sound(v.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.8f, 0.8f);
            }
            double clear = Fx.clear(pos, dir, speed);
            pos.add(dir.clone().multiply(clear));
            travelled[0] += speed;
            if (clear < speed - 0.01) {
                if (mythic) dk.ondskabensherre.eventyr.mythic.Cine.glint(pos, col.asRGB()); else flash(pos, col);
                Fx.p(pos, Particle.CRIT, 14, 0.4, 0.25);
                Fx.dust(pos, col, 2f, 10, 0.5);
                Fx.block(pos, Fx.groundData(pos.clone().add(dir).add(0, 1, 0)), 16, 0.4);
                Fx.sound(pos, Sound.BLOCK_STONE_HIT, 0.9f, 0.7f);
                Fx.sound(pos, Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.8f, 0.8f);
                Fx.sound(pos, Sound.ENTITY_WIND_CHARGE_WIND_BURST, 0.7f, 1.2f);
                return false;
            }
            return travelled[0] < range;
        }), () -> {
            Fx.dust(pos, col, 1.4f, 8, width * 0.4);
            Fx.p(pos, Particle.END_ROD, 4, width * 0.3, 0.02);
            fadeOut(blade, 5);
            fadeOut(cracks, 14);
        });
    }

    /** Glass-like block the slash crescent is made of, by element. */
    private static Material crescentBlock(String el) {
        return switch (el) {
            case "fire" -> Material.ORANGE_STAINED_GLASS;
            case "frost", "storm" -> Material.LIGHT_BLUE_STAINED_GLASS;
            case "water" -> Material.BLUE_STAINED_GLASS;
            case "holy" -> Material.YELLOW_STAINED_GLASS;
            case "void", "arcane" -> Material.PURPLE_STAINED_GLASS;
            case "shadow" -> Material.BLACK_STAINED_GLASS;
            case "blood" -> Material.RED_STAINED_GLASS;
            case "nature" -> Material.LIME_STAINED_GLASS;
            case "earth" -> Material.BROWN_STAINED_GLASS;
            default -> Material.WHITE_STAINED_GLASS;
        };
    }

    /** Blade segments of a slash wave crescent. */
    private static final int CRESCENT = 10;

    /** The crescent's glowing, outlined segments (spawned invisible; {@link #layCrescent} shapes them). */
    private static List<BlockDisplay> crescent(Location at, String el, Color col) {
        List<BlockDisplay> out = new ArrayList<>();
        BlockData data = crescentBlock(el).createBlockData();
        for (int i = 0; i < CRESCENT; i++) {
            BlockDisplay d = Fx.blockDisplay(at, data, 0.01f);
            d.setGlowing(true);
            d.setGlowColorOverride(col);
            out.add(d);
        }
        return out;
    }

    /**
     * Lays the crescent segments along the bow in front of {@code pos}: each a thin slab tangent to the curve,
     * tallest in the middle and tapering to the tips, scaled by {@code k} (0..1).
     */
    private static void layCrescent(List<BlockDisplay> blade, Location pos, Vector dir, Vector side, Vector lift, double width, double k) {
        int n = blade.size();
        for (int i = 0; i < n; i++) {
            BlockDisplay d = blade.get(i);
            if (!d.isValid()) continue;
            double x = -width + 2 * width * (i + 0.5) / n;
            double u = x / width;
            double bow = (1 - u * u) * 0.7;
            Vector tan = side.clone().add(dir.clone().multiply(-1.4 * x / (width * width))).normalize();
            Vector nrm = tan.clone().crossProduct(lift).normalize();
            Quaternionf q = new Quaternionf().setFromNormalized(new Matrix3f(
                    (float) tan.getX(), (float) tan.getY(), (float) tan.getZ(),
                    (float) lift.getX(), (float) lift.getY(), (float) lift.getZ(),
                    (float) nrm.getX(), (float) nrm.getY(), (float) nrm.getZ()));
            float seg = (float) (2 * width / n * 1.15 * k);
            float tall = (float) ((0.22 + 0.5 * (1 - u * u)) * k);
            Vector3f sc = new Vector3f(Math.max(0.01f, seg), Math.max(0.01f, tall), (float) (0.09 * k) + 0.01f);
            d.teleport(pos.clone().add(side.clone().multiply(x)).add(dir.clone().multiply(bow)));
            Fx.morph(d, Fx.pivot(q, sc), q, sc, 1);
        }
    }

    /** While a wave runs low over the ground it scores a dark crack into it (every 2 ticks, at most 10) and kicks up dust. */
    private static void crackUnder(Location pos, Vector dir, int t, List<BlockDisplay> cracks, String el) {
        RayTraceResult r = pos.getWorld().rayTraceBlocks(pos, new Vector(0, -1, 0), 2.6, FluidCollisionMode.NEVER, true);
        if (r == null || r.getHitBlock() == null) return;
        Location g = r.getHitPosition().toLocation(pos.getWorld());
        Fx.block(g.clone().add(0, 0.15, 0), r.getHitBlock().getBlockData(), 4, 0.35);
        if (t % 2 == 0) Fx.p(g.clone().add(0, 0.2, 0), Particle.CLOUD, 1, 0.3, 0.02);
        if (t % 2 != 0 || cracks.size() >= 10) return;
        cracks.add(crack(g.clone().add(0, 0.01, 0), Math.atan2(dir.getZ(), dir.getX()) + (Fx.rnd().nextDouble() - 0.5) * 0.7,
                1.5f, 0.13f + (float) Fx.rnd().nextDouble() * 0.08f, el.equals("fire"), null));
    }

    /**
     * A thin flat crack starting at {@code at} and running {@code len} blocks toward {@code yaw} (radians, 0 = +X).
     * It grows out over 3 ticks; dark, or a glowing magma seam when {@code hot}, outlined in {@code glow} if given.
     */
    private static BlockDisplay crack(Location at, double yaw, float len, float wide, boolean hot, Color glow) {
        BlockDisplay d = Fx.blockDisplay(at, (hot ? Material.MAGMA_BLOCK : Material.BLACK_CONCRETE).createBlockData(), 0.01f);
        if (!hot) d.setBrightness(new Display.Brightness(0, 0));
        if (glow != null) {
            d.setGlowing(true);
            d.setGlowColorOverride(glow);
        }
        Quaternionf q = new Quaternionf().rotateY((float) -yaw);
        Vector3f start = new Vector3f(0.01f, 0.03f, wide);
        d.setTransformation(new org.bukkit.util.Transformation(new Vector3f(0, 0, -wide / 2).rotate(q), q, start, new Quaternionf()));
        Fx.later(1, () -> {
            if (d.isValid()) Fx.morph(d, new Vector3f(0, 0, -wide / 2).rotate(new Quaternionf(q)), q, new Vector3f(len, 0.03f, wide), 3);
        });
        return d;
    }

    /** Shrinks displays away over {@code ticks}, then removes them (they are temp entities, so disable removes them too). */
    private static void fadeOut(List<BlockDisplay> list, int ticks) {
        for (BlockDisplay d : list) {
            if (!d.isValid()) continue;
            var tr = d.getTransformation();
            Fx.morph(d, new Vector3f(tr.getTranslation()).mul(0.02f), new Quaternionf(tr.getLeftRotation()), new Vector3f(0.01f), ticks);
        }
        List<BlockDisplay> copy = new ArrayList<>(list);
        Fx.later(ticks + 1, () -> copy.forEach(Fx::kill));
    }

    // ------------------------------------------------------------------ tsunami

    private static boolean tsunami(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double width = ctx.num("width", 9), distance = ctx.num("distance", 24), dmg = ctx.num("damage", 10), push = ctx.num("push", 1.6);
        Vector dir = Fx.flat(ctx);
        Vector side = new Vector(-dir.getZ(), 0, dir.getX());
        Location origin = c.getLocation().add(dir.clone().multiply(1.5));
        int segs = Math.max(3, Math.min(9, (int) Math.ceil(width / 1.5)));
        double segW = width / segs;
        float yaw = (float) Math.atan2(-dir.getX(), dir.getZ());
        Quaternionf rot = new Quaternionf().rotateY(-yaw);
        List<BlockDisplay> wall = new ArrayList<>();
        for (int i = 0; i < segs; i++) wall.add(Fx.blockDisplay(origin, Material.LIGHT_BLUE_STAINED_GLASS.createBlockData(), 1f));
        Set<UUID> hit = new HashSet<>();
        double speed = 0.8;
        int ticks = (int) Math.ceil(distance / speed);
        Fx.sound(origin, Sound.AMBIENT_UNDERWATER_ENTER, 1f, 0.6f);
        Fx.sound(origin, Sound.ENTITY_GENERIC_SPLASH, 1f, 0.5f);
        Fx.loop(0, 1, dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld.projectile(c.getUniqueId(), () -> wall.get(segs / 2).getLocation(), t -> {
            double along = t * speed;
            Location front = origin.clone().add(dir.clone().multiply(along));
            if (!front.isChunkLoaded()) return false;
            double h = Math.min(3.2, 0.6 + t * 0.35) * (t > ticks - 6 ? (ticks - t) / 6.0 : 1);
            for (int i = 0; i < segs; i++) {
                double x = (i + 0.5) * segW - width / 2;
                Location base = Fx.ground(front.clone().add(side.clone().multiply(x)));
                BlockDisplay d = wall.get(i);
                if (!d.isValid()) continue;
                Location dl = base.clone();
                dl.setYaw(0);
                dl.setPitch(0);
                d.teleport(dl);
                Vector3f size = new Vector3f((float) segW + 0.05f, (float) Math.max(0.2, h), 0.7f);
                Vector3f tr = new Vector3f(size.x / 2, 0, size.z / 2).rotate(rot).negate();
                Fx.morph(d, tr, rot, size, 1);
                if (t % 2 == 0) {
                    Fx.p(base.clone().add(0, h, 0), Particle.SPLASH, 4, segW * 0.4, 0.1, segW * 0.4, 0.1);
                    Fx.p(base.clone().add(0, h * 0.5, 0), Particle.BUBBLE_POP, 2, segW * 0.3, h * 0.3, segW * 0.3, 0.02);
                }
                if (t % 3 == 0) Fx.p(base.clone().add(dir.clone().multiply(-0.6)), Particle.FALLING_WATER, 3, segW * 0.4, h * 0.4, 0.2, 0);
            }
            if (t % 6 == 0) Fx.sound(front, Sound.ENTITY_GENERIC_SWIM, 1f, 0.6f);
            for (LivingEntity v : Fx.near(c, front, width / 2 + 2)) {
                Vector to = v.getLocation().toVector().subtract(front.toVector());
                double fwd = to.dot(dir);
                if (fwd < -1.2 || fwd > 1.2 || Math.abs(to.dot(side)) > width / 2 + 0.5) continue;
                v.setVelocity(dir.clone().multiply(push * 0.55).setY(0.22));
                v.setFireTicks(0);
                if (hit.add(v.getUniqueId())) {
                    Damage.deal(c, v, dmg);
                    Fx.p(Fx.center(v), Particle.SPLASH, 20, 0.4, 0.2);
                }
            }
            return t < ticks;
        }), () -> {
            for (BlockDisplay d : wall) {
                if (d.isValid()) Fx.p(d.getLocation().add(0, 0.5, 0), Particle.SPLASH, 10, 0.5, 0.1);
                Fx.kill(d);
            }
        });
        return true;
    }

    // ------------------------------------------------------------------ frost nova

    /** Frost gathers around the caster, then bursts outward as a ring of ice with jutting ice shards. */
    private static boolean frostNova(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6), dmg = ctx.num("damage", 6);
        int freeze = (int) ctx.num("freeze", 60);
        Color ice = Color.fromRGB(0xCFF2FF);
        Fx.sound(c.getLocation(), Sound.BLOCK_POWDER_SNOW_STEP, 1f, 0.6f);
        charge(c, () -> Fx.center(c), ice, Particle.SNOWFLAKE, Sound.BLOCK_AMETHYST_BLOCK_CHIME, wind(ctx, 8), () -> {
            Location o = c.getLocation();
            flash(o.clone().add(0, 1, 0), Color.fromRGB(0xBFEFFF));
            Fx.sound(o, Sound.BLOCK_GLASS_BREAK, 1.2f, 0.5f);
            Fx.sound(o, Sound.BLOCK_POWDER_SNOW_BREAK, 1f, 0.6f);
            Fx.sound(o, Sound.ENTITY_PLAYER_HURT_FREEZE, 0.9f, 0.7f);
            Fx.sound(o, Sound.ENTITY_BREEZE_WIND_BURST, 0.8f, 0.7f);
            Fx.p(o.clone().add(0, 1, 0), Particle.SNOWFLAKE, 30, 0.4, 0.25);
            Fx.loop(0, 1, t -> {
                double r = radius * (t + 1) / 5.0;
                Fx.ring(o.clone().add(0, 0.2, 0), r, Math.min(56, (int) (r * 8)), l -> Fx.dust(l, ice, 1.4f, 1, 0.05));
                Fx.ring(o.clone().add(0, 0.6, 0), r, Math.min(28, (int) (r * 4)), l -> Fx.p(l, Particle.SNOWFLAKE, 1, 0.05, 0.03));
                return t < 4;
            }, () -> Fx.loop(0, 4, t -> {
                Fx.p(o.clone().add(0, 1.5, 0), Particle.SNOWFLAKE, 8, radius * 0.4, 0.01);
                return t < 4;
            }, null));
            o.getWorld().spawnParticle(Particle.BLOCK, o.clone().add(0, 0.5, 0), 30, radius * 0.3, 0.2, radius * 0.3, 0, Material.ICE.createBlockData());
            shards(o, Material.PACKED_ICE.createBlockData(), 10, 1.0, Math.max(2.5, radius * 0.7), 0.8f, 16);
            for (LivingEntity v : Fx.near(c, o, radius)) {
                Damage.deal(c, v, dmg);
                OnHitAbilities.freeze(v, freeze);
                Fx.p(Fx.center(v), Particle.SNOWFLAKE, 8, 0.3, 0.05);
            }
        });
        return true;
    }

    // ------------------------------------------------------------------ fire ring

    /** Flames spiral in, then a ring of fire erupts around the caster's spot and burns for its duration. */
    private static boolean fireRing(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 6), dmg = ctx.num("damage", 6);
        int ticks = (int) (ctx.num("seconds", 4) * 20);
        Fx.sound(c.getLocation(), Sound.ITEM_FIRECHARGE_USE, 0.7f, 0.5f);
        charge(c, () -> Fx.center(c), Color.fromRGB(0xFF7A1A), Particle.FLAME, Sound.ENTITY_BLAZE_AMBIENT, wind(ctx, 8), () -> {
            Location o = c.getLocation();
            flash(o.clone().add(0, 1, 0), Color.fromRGB(0xFFB050));
            Fx.sound(o, Sound.ITEM_FIRECHARGE_USE, 1.2f, 0.5f);
            Fx.sound(o, Sound.ENTITY_BLAZE_SHOOT, 1f, 0.5f);
            Fx.sound(o, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 0.8f);
            Fx.ring(o.clone().add(0, 0.2, 0), radius, Math.min(90, (int) (radius * 12)), l -> Fx.p(l, Particle.FLAME, 1, 0.05, 0.08));
            Fx.ring(o.clone().add(0, 0.2, 0), radius, Math.min(16, (int) (radius * 2)), l -> {
                l.getWorld().spawnParticle(Particle.FLAME, l, 0, 0, 1, 0, 0.35);
                Fx.p(l, Particle.LAVA, 1, 0.1, 0);
            });
            Fx.p(o.clone().add(0, 0.5, 0), Particle.LARGE_SMOKE, 10, radius * 0.3, 0.02);
            MobAbilities.burnWebs(o, radius + 0.5);
            Fx.loop(2, 2, t -> {
                Fx.ring(o.clone().add(0, 0.15, 0), radius, Math.min(60, (int) (radius * 7)), l -> Fx.p(l, Particle.FLAME, 1, 0.08, 0.02));
                if (t % 2 == 0) Fx.ring(o.clone().add(0, 0.6, 0), radius, Math.min(20, (int) (radius * 2.5)), l -> Fx.p(l, Particle.SMALL_FLAME, 1, 0.1, 0.03));
                if (t % 5 == 0) {
                    Fx.sound(o, Sound.BLOCK_FIRE_AMBIENT, 1f, 0.8f);
                    for (LivingEntity v : Fx.near(c, o, radius + 0.5)) {
                        Damage.deal(c, v, dmg);
                        v.setFireTicks(Math.max(v.getFireTicks(), 60));
                        Fx.p(Fx.center(v), Particle.LAVA, 2, 0.2, 0);
                    }
                }
                return t * 2 < ticks;
            }, () -> {
                Fx.ring(o.clone().add(0, 0.4, 0), radius, Math.min(30, (int) (radius * 4)), l -> Fx.p(l, Particle.SMOKE, 1, 0.1, 0.02));
                Fx.sound(o, Sound.BLOCK_FIRE_EXTINGUISH, 0.8f, 0.8f);
            });
        });
        return true;
    }

    // ------------------------------------------------------------------ poison cloud

    private static boolean poisonCloud(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 4);
        int duration = (int) ctx.num("duration", 100);
        int amp = (int) ctx.num("amplifier", 1);
        Location o;
        if (ctx.target() != null && ctx.target().getWorld().equals(c.getWorld())
                && !"on_hurt".equals(ctx.trigger())) o = ctx.target().getLocation();
        else if (selfCentered(ctx)) o = c.getLocation();
        else o = Fx.ground(Fx.aim(ctx, 18));
        Location center = o.clone();
        Fx.sound(center, Sound.ENTITY_SPLASH_POTION_BREAK, 1f, 0.7f);
        Fx.sound(center, Sound.BLOCK_BREWING_STAND_BREW, 0.8f, 0.6f);
        Color a = Color.fromRGB(0x6BCB3A), b = Color.fromRGB(0x8A3AB8);
        Fx.loop(0, 4, t -> {
            for (int i = 0; i < Math.min(40, (int) (radius * radius * 2)); i++) {
                double ang = Fx.rnd().nextDouble() * Math.PI * 2, r = Math.sqrt(Fx.rnd().nextDouble()) * radius;
                Location l = center.clone().add(Math.cos(ang) * r, 0.2 + Fx.rnd().nextDouble() * 1.4, Math.sin(ang) * r);
                Fx.dust(l, i % 3 == 0 ? b : a, 1.8f, 1, 0.1);
            }
            if (t % 3 == 0) Fx.p(center.clone().add(0, 0.5, 0), Particle.SNEEZE, 6, radius * 0.5, 0.3, radius * 0.5, 0.01);
            if (t % 2 == 0) for (LivingEntity v : Fx.near(c, center.clone().add(0, 0.8, 0), radius + 0.5)) Fx.effect(v, PotionEffectType.POISON, 50, amp);
            return t * 4 < duration;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ vortex

    /** Air gathers at the eye, a wind burst opens the vortex, and it collapses with a final gust. */
    private static boolean vortex(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 10), strength = ctx.num("strength", 0.8), dmg = ctx.num("damage", 0);
        int duration = (int) ctx.num("duration", 60);
        boolean follow = selfCentered(ctx);
        Location fixed = follow ? null : Fx.ground(Fx.aim(ctx, 24)).add(0, 0.5, 0);
        Color air = Color.fromRGB(0xBFC8D6);
        Supplier<Location> eye = () -> follow ? c.getLocation().add(0, 0.5, 0) : fixed;
        Fx.sound(eye.get(), Sound.ENTITY_BREEZE_WHIRL, 1f, 0.5f);
        charge(c, eye, air, Particle.CLOUD, Sound.ENTITY_BREEZE_CHARGE, wind(ctx, 8), () -> {
            Location start = eye.get();
            flash(start.clone().add(0, 0.5, 0), Color.fromRGB(0xE8F0FF));
            Fx.sound(start, Sound.ENTITY_BREEZE_WIND_BURST, 1.2f, 0.6f);
            Fx.sound(start, Sound.ENTITY_BREEZE_WHIRL, 1.2f, 0.5f);
            Fx.sound(start, Sound.ENTITY_ENDER_DRAGON_FLAP, 0.8f, 0.7f);
            Fx.ring(start.clone().add(0, 0.2, 0), radius * 0.6, Math.min(40, (int) (radius * 4)), l -> Fx.p(l, Particle.CLOUD, 1, 0.05, 0.12));
            Location[] last = {start};
            Fx.loop(0, 1, t -> {
                if (!c.isValid()) return false;
                Location o = eye.get();
                last[0] = o;
                for (int arm = 0; arm < 3; arm++) {
                    for (int k = 0; k < 6; k++) {
                        double r = radius * (1 - ((t * 0.06 + k / 6.0) % 1));
                        double a = arm * Math.PI * 2 / 3 + t * 0.25 + (radius - r) * 0.35;
                        Location l = o.clone().add(Math.cos(a) * r, 0.2 + (radius - r) * 0.12, Math.sin(a) * r);
                        if (k % 2 == 0) Fx.p(l, Particle.CLOUD, 1, 0.02, 0);
                        else Fx.dust(l, air, 1.1f, 1, 0.02);
                    }
                }
                if (t % 20 == 0) Fx.sound(o, Sound.ENTITY_BREEZE_IDLE_AIR, 1f, 0.6f);
                for (LivingEntity v : Fx.near(c, o, radius)) {
                    Vector to = o.toVector().subtract(v.getLocation().toVector());
                    double dist = to.clone().setY(0).length();
                    if (dist < 1.2) continue;
                    Vector radial = to.clone().setY(0).multiply(strength * 0.3 / dist);
                    Vector tangent = new Vector(-to.getZ(), 0, to.getX()).multiply(strength * 0.18 / dist);
                    Vector vel = v.getVelocity();
                    v.setVelocity(new Vector(vel.getX() * 0.5, vel.getY(), vel.getZ() * 0.5).add(radial).add(tangent));
                    if (dmg > 0 && t % 20 == 0) Damage.deal(c, v, dmg);
                }
                return t < duration;
            }, () -> {
                Location o = last[0];
                Fx.p(o.clone().add(0, 0.5, 0), Particle.CLOUD, 20, radius * 0.25, 0.08);
                Fx.p(o.clone().add(0, 0.5, 0), Particle.GUST, 1, 0, 0);
                Fx.sound(o, Sound.ENTITY_BREEZE_WIND_BURST, 1f, 0.9f);
            });
        });
        return true;
    }

    // ------------------------------------------------------------------ black hole

    /** Most torn-loose block displays alive per black hole (plus its core: well inside the 24-display budget). */
    private static final int HOLE_DEBRIS = 20;

    /** A block display torn loose by a black hole: polar position around the core, spiralling inward. */
    private static final class Debris {
        final BlockDisplay d;
        final float size;
        double r, a, h, speed;
        int age;

        Debris(BlockDisplay d, double r, double a, double h, float size) {
            this.d = d;
            this.r = r;
            this.a = a;
            this.h = h;
            this.size = size;
        }
    }

    /**
     * Void spirals into a point, implodes into the black hole, and the hole bursts when it dies. While it lives it
     * tears copies of the real blocks around it loose (display entities only: the world is never changed); they
     * spiral in, accelerate, shrink and vanish into the core.
     */
    private static boolean blackHole(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 9), dmg = ctx.num("damage", 3);
        int duration = (int) ctx.num("duration", 100);
        Location o = c instanceof Player ? Fx.ground(Fx.aim(ctx, 24)).add(0, 1.6, 0) : c.getLocation().add(0, c.getHeight() + 1.5, 0);
        Color violet = Color.fromRGB(0x5A1E8C);
        Color dark = Color.fromRGB(0x12081C);
        Fx.sound(o, Sound.BLOCK_PORTAL_TRIGGER, 0.6f, 1.6f);
        charge(c, () -> o, violet, Particle.REVERSE_PORTAL, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, wind(ctx, 10), () -> {
            flash(o, Color.fromRGB(0x7A3AC0));
            Fx.p(o, Particle.REVERSE_PORTAL, 40, 0.1, 0.5);
            Fx.sound(o, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1.2f, 0.5f);
            Fx.sound(o, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.9f, 0.6f);
            Fx.sound(o, Sound.ENTITY_ENDERMAN_TELEPORT, 0.8f, 0.5f);
            Fx.sound(o, Sound.ENTITY_WARDEN_HEARTBEAT, 1.2f, 0.5f);
            BlockDisplay core = Fx.blockDisplay(o, Material.BLACK_CONCRETE.createBlockData(), 0.2f);
            List<Debris> debris = new ArrayList<>();
            double reach = Math.min(radius, 10);
            Fx.loop(0, 1, t -> {
                float size = (float) (t < 10 ? 0.2 + t * 0.12 : t > duration - 6 ? Math.max(0.1, 1.4 * (duration - t) / 6.0) : 1.4);
                Quaternionf q = new Quaternionf().rotateXYZ(t * 0.11f, t * 0.17f, t * 0.07f);
                if (core.isValid()) Fx.morph(core, Fx.pivot(q, new Vector3f(size)), q, new Vector3f(size), 1);
                for (int i = 0; i < 6; i++) {
                    double a = t * 0.3 + i * Math.PI / 3, r = 1 + ((t * 0.15 + i * 0.37) % 1) * (radius * 0.6);
                    Location l = o.clone().add(Math.cos(a) * r, Math.sin(a * 0.5) * 0.4, Math.sin(a) * r);
                    Fx.dust(l, violet, 1.2f, 1, 0.02);
                }
                lensing(o, t, dark, violet);
                // sucked-in streaks: reverse portal motes start out wide and fly into the core
                for (int i = 0; i < 3; i++) {
                    Vector off = new Vector(Fx.rnd().nextGaussian(), Fx.rnd().nextGaussian() * 0.5, Fx.rnd().nextGaussian())
                            .normalize().multiply(2.5 + Fx.rnd().nextDouble() * 2);
                    o.getWorld().spawnParticle(Particle.REVERSE_PORTAL, o.clone().add(off), 0, -off.getX(), -off.getY(), -off.getZ(), 0.09);
                }
                Fx.p(o, Particle.REVERSE_PORTAL, 4, 0.6, 0.05);
                if (t % 3 == 0) Fx.p(o, Particle.SQUID_INK, 2, 0.3, 0.01);
                if (t % 20 == 0) Fx.sound(o, Sound.BLOCK_PORTAL_AMBIENT, 0.9f, 0.5f);
                if (t % 12 == 0) Fx.sound(o, Sound.ENTITY_WARDEN_HEARTBEAT, 1.1f, 0.5f);
                if (t % 30 == 5) {
                    Fx.sound(o, Sound.BLOCK_CONDUIT_AMBIENT_SHORT, 1.2f, 0.5f);
                    Fx.sound(o, Sound.BLOCK_RESPAWN_ANCHOR_AMBIENT, 1f, 0.5f);
                }
                if (t % 2 == 0 && t < duration - 14) {
                    for (int k = 0; k < 2 && debris.size() < HOLE_DEBRIS; k++) tearLoose(o, reach, debris);
                }
                stepDebris(o, debris);
                for (LivingEntity v : Fx.near(c, o, radius)) {
                    Vector to = o.toVector().subtract(Fx.center(v).toVector());
                    double dist = to.length();
                    if (dist < 0.8) continue;
                    double pull = 0.2 + 0.34 * (1 - dist / radius);
                    v.setVelocity(v.getVelocity().multiply(0.6).add(to.multiply(pull / dist)));
                    if (t % 10 == 0) Damage.deal(c, v, dist < 2.5 ? dmg : dmg * 0.5);
                }
                return t < duration;
            }, () -> {
                Fx.kill(core);
                for (Debris b : debris) Fx.kill(b.d);
                debris.clear();
                flash(o, Color.fromRGB(0x9A5AE0));
                Fx.p(o, Particle.EXPLOSION, 2, 0.3, 0);
                Fx.dust(o, violet, 2.5f, 20, 0.8);
                Fx.p(o, Particle.REVERSE_PORTAL, 40, 0.2, 0.6);
                Fx.p(o, Particle.END_ROD, 12, 0.2, 0.25);
                Fx.sound(o, Sound.BLOCK_RESPAWN_ANCHOR_DEPLETE, 1.2f, 0.6f);
                Fx.sound(o, Sound.ENTITY_GENERIC_EXPLODE, 0.8f, 0.6f);
                Fx.sound(o, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.5f, 1.4f);
                for (LivingEntity v : Fx.near(c, o, 3)) Damage.knock(v, o, 0.6, 0.4);
            });
        });
        return true;
    }

    /** Dark gravitational lensing: a horizontal and a slowly tilting ring of near-black dust around the core. */
    private static void lensing(Location o, int t, Color dark, Color rim) {
        double r = 2.1 + 0.15 * Math.sin(t * 0.25);
        double tilt = t * 0.06;
        for (int i = 0; i < 14; i++) {
            double a = i * Math.PI * 2 / 14 + t * 0.2;
            double x = Math.cos(a) * r, z = Math.sin(a) * r;
            Fx.dust(o.clone().add(x, 0, z), dark, 1.7f, 1, 0);
            if (i % 2 == 0) {
                double y = z * Math.sin(tilt), zz = z * Math.cos(tilt);
                Fx.dust(o.clone().add(x * 0.85, y * 0.85, zz * 0.85), i % 4 == 0 ? rim : dark, 1.4f, 1, 0);
            }
        }
    }

    /**
     * Finds a real surface block near the hole (ground below or a wall/ceiling in a random direction) and spawns a
     * display copy of it there that will be pulled in. Never touches the block itself.
     */
    private static void tearLoose(Location o, double reach, List<Debris> debris) {
        World w = o.getWorld();
        Vector dir = new Vector(Fx.rnd().nextGaussian(), -Math.abs(Fx.rnd().nextGaussian()) * 1.4 - 0.2, Fx.rnd().nextGaussian()).normalize();
        RayTraceResult hit = w.rayTraceBlocks(o, dir, reach, FluidCollisionMode.NEVER, true);
        if (hit == null || hit.getHitBlock() == null) return;
        Block b = hit.getHitBlock();
        Material m = b.getType();
        if (!m.isSolid() || m.isAir() || m.getHardness() < 0 || m == Material.BARRIER || m.isInteractable()) return;
        if (b.getState(false) instanceof TileState) return;
        BlockData data = b.getBlockData();
        Location at = b.getLocation().add(0.5, 0.5, 0.5);
        Vector rel = at.toVector().subtract(o.toVector());
        double r = Math.hypot(rel.getX(), rel.getZ());
        if (r < 1.2) return;
        float size = (float) (0.55 + Fx.rnd().nextDouble() * 0.35);
        BlockDisplay d = Fx.blockDisplay(at, data, size);
        debris.add(new Debris(d, r, Math.atan2(rel.getZ(), rel.getX()), rel.getY(), size));
        Fx.block(at.clone().add(0, 0.5, 0), data, 10, 0.3);
        Fx.p(at, Particle.CRIT, 3, 0.3, 0.1);
        Fx.sound(at, data.getSoundGroup().getBreakSound(), 0.7f, 0.6f + (float) Fx.rnd().nextDouble() * 0.2f);
    }

    /** Moves every torn-loose block one tick along its inward spiral; blocks that reach the core vanish into it. */
    private static void stepDebris(Location o, List<Debris> debris) {
        for (Iterator<Debris> it = debris.iterator(); it.hasNext(); ) {
            Debris b = it.next();
            if (!b.d.isValid()) {
                it.remove();
                continue;
            }
            b.age++;
            Location l;
            if (b.age <= 5) {                        // breaking free: shudders, then lifts out of its socket
                b.h += 0.08;
                l = o.clone().add(Math.cos(b.a) * b.r + Fx.rnd().nextGaussian() * 0.04, b.h, Math.sin(b.a) * b.r + Fx.rnd().nextGaussian() * 0.04);
            } else {
                b.speed = Math.min(0.9, b.speed + 0.018 + 0.03 / (b.r + 0.5));
                b.r = Math.max(0, b.r - b.speed);
                b.a += 0.12 + 0.9 / (b.r + 1.2);
                b.h *= 0.86;
                l = o.clone().add(Math.cos(b.a) * b.r, b.h, Math.sin(b.a) * b.r);
                if (b.age % 2 == 0) Fx.block(l, b.d.getBlock(), 1, 0.05);
            }
            if (b.r < 0.55) {
                Fx.p(o, Particle.REVERSE_PORTAL, 4, 0.15, 0.05);
                Fx.kill(b.d);
                it.remove();
                continue;
            }
            float s = (float) (b.size * Math.min(1, 0.15 + b.r / 3.5));
            Quaternionf q = new Quaternionf().rotateXYZ(b.age * 0.31f, b.age * 0.23f + (float) b.a, b.age * 0.17f);
            b.d.teleport(l);
            Fx.morph(b.d, Fx.pivot(q, new Vector3f(s)), q, new Vector3f(s), 1);
        }
    }

    // ------------------------------------------------------------------ quake

    private static boolean quake(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        double radius = ctx.num("radius", 12), dmg = ctx.num("damage", 3);
        int duration = (int) ctx.num("duration", 60);
        Location o = c.getLocation();
        BlockData ground = Fx.groundData(o);
        Fx.sound(o, Sound.ENTITY_WARDEN_EMERGE, 1f, 0.7f);
        Fx.loop(0, 2, t -> {
            for (int i = 0; i < 14; i++) {
                double a = Fx.rnd().nextDouble() * Math.PI * 2, r = Math.sqrt(Fx.rnd().nextDouble()) * radius;
                Location l = Fx.ground(o.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r)).add(0, 0.1, 0);
                Fx.block(l, Fx.groundData(l), 3, 0.3);
            }
            if (t % 3 == 0) Fx.sound(o, Sound.ENTITY_RAVAGER_STEP, 1.2f, 0.5f);
            if (t % 5 == 0) {
                Fx.sound(o, Sound.BLOCK_DEEPSLATE_BREAK, 1f, 0.5f);
                Fx.ring(o.clone().add(0, 0.1, 0), radius, Math.min(60, (int) (radius * 5)), l -> Fx.block(l, ground, 1, 0.1));
                for (LivingEntity v : Fx.near(c, o, radius)) {
                    if (!v.isOnGround()) continue;
                    Damage.deal(c, v, dmg);
                    Fx.effect(v, PotionEffectType.SLOWNESS, 25, 1);
                    v.setVelocity(v.getVelocity().add(new Vector(Fx.rnd().nextGaussian() * 0.08, 0.25, Fx.rnd().nextGaussian() * 0.08)));
                }
            }
            return t * 2 < duration;
        }, null);
        return true;
    }

    // ------------------------------------------------------------------ holy smite

    /**
     * A golden ring tightens on the target while light gathers in the sky under a rising chime, then a pillar of
     * light (one block display) slams down with a flash, layered bells and thunder, and sparks drift down after.
     */
    private static boolean holySmite(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        double radius = ctx.num("radius", 4), dmg = ctx.num("damage", 12);
        LivingEntity target = Fx.focus(ctx, 24);
        Location fixed = target == null ? Fx.ground(Fx.aim(ctx, 24)) : null;
        Color gold = Color.fromRGB(0xFFE08A);
        Location[] at = {fixed != null ? fixed : Fx.ground(target.getLocation())};
        int wind = 14;
        Fx.sound(at[0], Sound.BLOCK_BEACON_POWER_SELECT, 1f, 1.6f);
        Fx.loop(0, 1, t -> {
            if (target != null && target.isValid() && t < wind - 5) at[0] = Fx.ground(target.getLocation());
            Location g = at[0];
            if (t < wind) {
                double k = t / (double) wind;
                double r = radius * (1 - k * 0.5);
                Fx.ring(g.clone().add(0, 0.15, 0), r, Math.max(14, (int) (r * 6)), l -> Fx.dust(l, gold, 1.1f + (float) k, 1, 0));
                if (t % 2 == 0) Fx.line(g.clone().add(0, 12, 0), g.clone().add(0, 12 - t * 0.85, 0), 0.6, l -> Fx.p(l, Particle.END_ROD, 1, 0.02, 0));
                Location sky = g.clone().add(0, 12, 0);
                double sr = 2.5 * (1 - k) + 0.3;
                for (int i = 0; i < 6; i++) {
                    double a = i * Math.PI / 3 + t * 0.5;
                    Fx.dust(sky.clone().add(Math.cos(a) * sr, 0, Math.sin(a) * sr), gold, 1.4f, 1, 0.01);
                }
                if (t % 2 == 0) Fx.sound(g, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.9f, 0.7f + (float) k * 1.2f);
                return true;
            }
            flash(g.clone().add(0, 1, 0), Color.fromRGB(0xFFF2C0));
            pillar(g, gold);
            Fx.line(g.clone().add(0, 14, 0), g, 0.35, l -> Fx.dust(l, gold, 2.2f, 1, 0.12));
            Fx.line(g.clone().add(0, 14, 0), g, 1.0, l -> Fx.p(l, Particle.END_ROD, 1, 0.15, 0.02));
            Fx.p(g.clone().add(0, 0.3, 0), Particle.FIREWORK, 30, radius * 0.3, 0.15);
            Fx.ring(g.clone().add(0, 0.2, 0), radius, Math.max(16, (int) (radius * 8)), l -> Fx.p(l, Particle.END_ROD, 1, 0.02, 0.05));
            Fx.sound(g, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 1.1f, 1.3f);
            Fx.sound(g, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.6f, 1.6f);
            Fx.sound(g, Sound.BLOCK_BELL_USE, 1f, 1.6f);
            Fx.sound(g, Sound.BLOCK_BELL_RESONATE, 0.8f, 1.2f);
            Fx.sound(g, Sound.BLOCK_BEACON_ACTIVATE, 0.8f, 1.8f);
            for (LivingEntity v : Fx.near(c, g.clone().add(0, 0.5, 0), radius)) {
                damageHit.accept(v, dmg);
                Fx.effect(v, PotionEffectType.GLOWING, 60, 0);
                v.setVelocity(v.getVelocity().add(new Vector(0, 0.3, 0)));
            }
            Fx.loop(2, 3, k -> {
                Fx.p(g.clone().add(0, 2.5, 0), Particle.END_ROD, 4, radius * 0.4, 0.01);
                Fx.dust(g.clone().add(0, 1.5, 0), gold, 1f, 3, radius * 0.4);
                return k < 5;
            }, null);
            return false;
        }, null);
        return true;
    }

    /** A column of light that slams in wide and thins away over 8 ticks (one display). */
    private static void pillar(Location g, Color col) {
        BlockDisplay d = Fx.blockDisplay(g.clone().add(0, 7, 0), Material.YELLOW_STAINED_GLASS.createBlockData(), 1f);
        d.setGlowing(true);
        d.setGlowColorOverride(col);
        Quaternionf q = new Quaternionf();
        Vector3f wide = new Vector3f(1.6f, 14f, 1.6f);
        d.setTransformation(new org.bukkit.util.Transformation(Fx.pivot(q, wide), q, wide, new Quaternionf()));
        Fx.loop(2, 1, t -> {
            if (!d.isValid()) return false;
            if (t == 0) {
                Vector3f thin = new Vector3f(0.05f, 14f, 0.05f);
                Fx.morph(d, Fx.pivot(q, thin), q, thin, 7);
            }
            return t < 8;
        }, () -> Fx.kill(d));
    }

    // ------------------------------------------------------------------ blood nova

    private static boolean bloodNova(AbilityContext ctx) {
        LivingEntity c = ctx.caster();
        var damageHit = dk.ondskabensherre.eventyr.mythic.Cine.damage(ctx);
        double radius = ctx.num("radius", 6), dmg = ctx.num("damage", 8), heal = ctx.num("heal_percent", 0.3);
        Location o = c.getLocation().add(0, 1, 0);
        Color blood = Color.fromRGB(0x9E0F1A), dark = Color.fromRGB(0x4A0509);
        Fx.sound(o, Sound.ENTITY_WARDEN_HEARTBEAT, 1.4f, 1f);
        Fx.sound(o, Sound.ENTITY_EVOKER_CAST_SPELL, 0.8f, 0.6f);
        Fx.loop(0, 1, t -> {
            double r = radius * (t + 1) / 4.0;
            Fx.ring(o.clone().add(0, -0.6 + t * 0.1, 0), r, Math.min(60, (int) (r * 8)), l -> Fx.dust(l, t % 2 == 0 ? blood : dark, 1.6f, 1, 0.05));
            return t < 3;
        }, null);
        Fx.p(o, Particle.DAMAGE_INDICATOR, 12, 0.6, 0.2);
        double dealt = 0;
        for (LivingEntity v : Fx.near(c, o, radius)) {
            double before = v.getHealth();
            damageHit.accept(v, dmg);
            dealt += Math.max(0, before - Math.max(0, v.getHealth()));
            Fx.line(Fx.center(v), o, 0.6, l -> Fx.dust(l, blood, 0.9f, 1, 0.02));
        }
        if (dealt > 0) {
            Fx.heal(c, dealt * heal);
            Fx.p(o.clone().add(0, 0.8, 0), Particle.HEART, 3, 0.4, 0);
        }
        return true;
    }
}
