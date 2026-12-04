package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.util.Damage;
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
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * On-hit modifiers: lifesteal, crit, ignite, freeze, bleed, poison, wither, knockup, chain, execute, stun.
 * They modify the {@link EntityDamageByEntityEvent} in {@code ctx.event()} or act on {@code ctx.target()}.
 * Proc-based modifiers (crit, execute) return false when they do not proc, so no cooldown starts.
 */
final class OnHitAbilities {
    private OnHitAbilities() {}

    private static final Map<UUID, int[]> BLEEDING = new HashMap<>();
    private static int iceShown;

    static void register(AbilityModule m) {
        m.register("lifesteal", OnHitAbilities::lifesteal);
        m.register("crit", OnHitAbilities::crit);
        m.register("ignite", OnHitAbilities::ignite);
        m.register("freeze", OnHitAbilities::freezeHit);
        m.register("bleed", OnHitAbilities::bleed);
        m.register("poison", OnHitAbilities::poison);
        m.register("wither", OnHitAbilities::wither);
        m.register("knockup", OnHitAbilities::knockup);
        m.register("chain", OnHitAbilities::chain);
        m.register("execute", OnHitAbilities::execute);
        m.register("stun", OnHitAbilities::stun);
    }

    private static LivingEntity victim(AbilityContext ctx) {
        LivingEntity t = ctx.target();
        return t != null && t.isValid() && !t.isDead() && Fx.foe(ctx.caster(), t) ? t : null;
    }

    private static EntityDamageByEntityEvent hit(AbilityContext ctx) {
        return ctx.event() instanceof EntityDamageByEntityEvent e && !e.isCancelled() ? e : null;
    }

    /** A small floating word over an entity (crit, execute, heals). */
    static void popup(LivingEntity t, String text, int rgb) {
        Location at = t.getLocation().add(Fx.rnd().nextGaussian() * 0.2, t.getHeight() + 0.3, Fx.rnd().nextGaussian() * 0.2);
        TextDisplay d = Fx.temp(t.getWorld().spawn(at, TextDisplay.class, td -> {
            td.setPersistent(false);
            td.text(Component.text(text, TextColor.color(rgb)));
            td.setBillboard(Display.Billboard.CENTER);
            td.setShadowed(true);
            td.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            td.setTeleportDuration(10);
        }));
        Fx.later(1, () -> { if (d.isValid()) d.teleport(d.getLocation().add(0, 0.6, 0)); });
        Fx.later(14, () -> Fx.kill(d));
    }

    // ------------------------------------------------------------------ modifiers

    private static boolean lifesteal(AbilityContext ctx) {
        EntityDamageByEntityEvent e = hit(ctx);
        LivingEntity t = victim(ctx);
        if (e == null || t == null) return false;
        double amount = e.getDamage() * ctx.num("percent", 0.15);
        if (amount <= 0) return false;
        Fx.heal(ctx.caster(), amount);
        Location from = Fx.center(t), to = Fx.center(ctx.caster());
        Fx.line(from, to, 0.8, l -> Fx.dust(l, Color.fromRGB(0xB0121F), 0.8f, 1, 0.03));
        if (Fx.rnd().nextInt(3) == 0) Fx.p(to.add(0, 0.6, 0), Particle.HEART, 1, 0.2, 0);
        return true;
    }

    private static boolean crit(AbilityContext ctx) {
        EntityDamageByEntityEvent e = hit(ctx);
        LivingEntity t = victim(ctx);
        if (e == null || t == null || Fx.rnd().nextDouble() >= ctx.num("chance", 0.2)) return false;
        e.setDamage(e.getDamage() * ctx.num("multiplier", 2.0));
        Location at = Fx.center(t);
        Fx.p(at, Particle.CRIT, 18, 0.35, 0.35);
        Fx.p(at, Particle.ENCHANTED_HIT, 10, 0.3, 0.2);
        Fx.sound(at, Sound.ENTITY_PLAYER_ATTACK_CRIT, 1f, 0.8f);
        popup(t, "Crit!", 0xFFD24A);
        return true;
    }

    private static boolean ignite(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        t.setFireTicks(Math.max(t.getFireTicks(), (int) (ctx.num("seconds", 4) * 20)));
        Fx.p(Fx.center(t), Particle.FLAME, 10, 0.3, 0.03);
        Fx.sound(t.getLocation(), Sound.ITEM_FIRECHARGE_USE, 0.5f, 1.4f);
        return true;
    }

    private static boolean freezeHit(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        freeze(t, (int) ctx.num("ticks", 40));
        return true;
    }

    /** Roots {@code t} in ice for {@code ticks} (halved for boss-sized health), then chills it. */
    static void freeze(LivingEntity t, int ticks) {
        if (ticks <= 0) return;
        int hold = Fx.maxHealth(t) > 150 ? ticks / 2 : ticks;
        Freeze.hold(t, hold, false);
        t.setFreezeTicks(Math.max(t.getFreezeTicks(), 130));
        Location at = t.getLocation();
        Fx.p(Fx.center(t), Particle.SNOWFLAKE, 14, 0.4, 0.03);
        Fx.sound(at, Sound.BLOCK_GLASS_PLACE, 0.8f, 1.4f);
        if (iceShown < 16) {
            iceShown++;
            float w = (float) t.getWidth() + 0.3f, h = (float) t.getHeight() + 0.2f;
            BlockDisplay ice = Fx.blockDisplay(at, Material.ICE.createBlockData(), 1f);
            ice.setTransformation(new Transformation(new Vector3f(-w / 2, -0.05f, -w / 2), new Quaternionf(), new Vector3f(w, h, w), new Quaternionf()));
            Fx.later(hold, () -> {
                iceShown--;
                if (ice.isValid()) ice.getWorld().spawnParticle(Particle.BLOCK, ice.getLocation().add(0, h / 2, 0), 16, w * 0.3, h * 0.3, w * 0.3, 0, Material.ICE.createBlockData());
                Fx.kill(ice);
                if (t.isValid()) Fx.sound(t.getLocation(), Sound.BLOCK_GLASS_BREAK, 0.6f, 1.6f);
            });
        }
        Fx.later(hold, () -> { if (t.isValid()) Fx.effect(t, PotionEffectType.SLOWNESS, 40, 1); });
    }

    private static boolean bleed(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        LivingEntity c = ctx.caster();
        double dmg = ctx.num("damage", 1);
        int seconds = (int) Math.max(1, ctx.num("seconds", 5));
        int[] left = BLEEDING.get(t.getUniqueId());
        Fx.dust(Fx.center(t), Color.fromRGB(0x8A0A12), 1.4f, 6, 0.25);
        if (left != null) {
            left[0] = Math.max(left[0], seconds);
            return true;
        }
        int[] state = {seconds};
        BLEEDING.put(t.getUniqueId(), state);
        Fx.loop(20, 20, i -> {
            if (!t.isValid() || t.isDead() || state[0]-- <= 0) return false;
            Damage.deal(c.isValid() ? c : t, t, dmg);
            Location at = Fx.center(t);
            Fx.dust(at, Color.fromRGB(0x8A0A12), 1.2f, 5, 0.25);
            Fx.p(at, Particle.DAMAGE_INDICATOR, 1, 0.2, 0);
            return true;
        }, () -> BLEEDING.remove(t.getUniqueId(), state));
        return true;
    }

    private static boolean poison(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        Fx.effect(t, PotionEffectType.POISON, (int) (ctx.num("seconds", 4) * 20), (int) ctx.num("amplifier", 0));
        Fx.dust(Fx.center(t), Color.fromRGB(0x6BCB3A), 1.2f, 6, 0.3);
        return true;
    }

    private static boolean wither(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        Fx.effect(t, PotionEffectType.WITHER, (int) (ctx.num("seconds", 3) * 20), (int) ctx.num("amplifier", 0));
        Fx.p(Fx.center(t), Particle.SMOKE, 8, 0.3, 0.02);
        Fx.dust(Fx.center(t), Color.fromRGB(0x2B2B2B), 1.2f, 4, 0.3);
        return true;
    }

    private static boolean knockup(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        double power = ctx.num("power", 0.7);
        Fx.later(1, () -> {
            if (!t.isValid()) return;
            t.setVelocity(t.getVelocity().setY(Math.max(t.getVelocity().getY(), power)));
            Fx.p(t.getLocation(), Particle.CLOUD, 6, 0.3, 0.03);
        });
        Fx.sound(t.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 0.7f, 1.3f);
        return true;
    }

    private static boolean chain(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null) return false;
        LivingEntity c = ctx.caster();
        int targets = (int) Math.max(1, ctx.num("targets", 2));
        double dmg = ctx.num("damage", 4), range = ctx.num("range", 5);
        Set<UUID> done = new HashSet<>();
        done.add(t.getUniqueId());
        LivingEntity from = t;
        boolean any = false;
        for (int i = 0; i < targets; i++) {
            LivingEntity next = null;
            List<LivingEntity> near = Fx.near(c, from.getLocation(), range);
            for (LivingEntity e : near) if (!done.contains(e.getUniqueId())) { next = e; break; }
            if (next == null) break;
            done.add(next.getUniqueId());
            Fx.arc(Fx.center(from), Fx.center(next), Color.fromRGB(0xBFE3FF));
            Damage.deal(c, next, dmg);
            from = next;
            any = true;
        }
        if (any) Fx.sound(t.getLocation(), Sound.ENTITY_BREEZE_SHOOT, 0.6f, 2f);
        return any;
    }

    private static boolean execute(AbilityContext ctx) {
        EntityDamageByEntityEvent e = hit(ctx);
        LivingEntity t = victim(ctx);
        if (e == null || t == null) return false;
        if (t.getHealth() / Fx.maxHealth(t) >= ctx.num("threshold", 0.2)) return false;
        e.setDamage(e.getDamage() * ctx.num("multiplier", 2.0));
        Location at = Fx.center(t);
        Fx.dust(at, Color.fromRGB(0x5A0000), 1.8f, 12, 0.35);
        Fx.p(at, Particle.SWEEP_ATTACK, 1, 0, 0);
        Fx.sound(at, Sound.ENTITY_PLAYER_ATTACK_STRONG, 1f, 0.6f);
        Fx.sound(at, Sound.ITEM_TRIDENT_HIT, 0.8f, 0.6f);
        popup(t, "Execute", 0xD43030);
        return true;
    }

    private static boolean stun(AbilityContext ctx) {
        LivingEntity t = victim(ctx);
        if (t == null || Freeze.held(t)) return false;
        int ticks = (int) ctx.num("ticks", 30);
        if (Fx.maxHealth(t) > 150) ticks /= 2;
        Freeze.hold(t, ticks, false);
        Fx.sound(t.getLocation(), Sound.BLOCK_ANVIL_PLACE, 0.5f, 1.8f);
        int total = ticks;
        Fx.loop(0, 2, i -> {
            if (!t.isValid() || i * 2 >= total) return false;
            Location head = t.getLocation().add(0, t.getHeight() + 0.25, 0);
            for (int k = 0; k < 3; k++) {
                double a = i * 0.5 + k * Math.PI * 2 / 3;
                Fx.p(head.clone().add(new Vector(Math.cos(a) * 0.45, 0, Math.sin(a) * 0.45)), Particle.ELECTRIC_SPARK, 1, 0, 0);
            }
            return true;
        }, null);
        return true;
    }
}
