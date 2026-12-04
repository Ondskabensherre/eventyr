package dk.ondskabensherre.eventyr.colosseum;

import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Random;

/**
 * Elite affixes: picked by weight and minimum wave, shown as a coloured prefix over the elite's head, and their
 * behaviour (stat changes on spawn, a light per-elite tick every 10 ticks, damage hooks and death effects).
 */
final class Affixes {
    private Affixes() {}

    /** Set while an affix deals damage itself, so it is not scaled or reflected again. */
    static boolean internal;

    static List<ColosseumDef.Affix> roll(ColosseumDef def, int wave, int count, boolean boss, Random rnd) {
        List<ColosseumDef.Affix> pool = new ArrayList<>();
        for (ColosseumDef.Affix a : def.affixes) if (a.id != null && wave >= a.min_wave && (!boss || a.boss_ok)) pool.add(a);
        List<ColosseumDef.Affix> out = new ArrayList<>();
        while (out.size() < count && !pool.isEmpty()) {
            double total = 0;
            for (ColosseumDef.Affix a : pool) total += Math.max(0, a.weight);
            if (total <= 0) break;
            double r = rnd.nextDouble() * total;
            ColosseumDef.Affix pick = pool.getLast();
            for (ColosseumDef.Affix a : pool) {
                r -= Math.max(0, a.weight);
                if (r < 0) { pick = a; break; }
            }
            out.add(pick);
            pool.remove(pick);
        }
        return out;
    }

    /** Applies stat affixes and the name prefix. */
    static void apply(Waves.Enemy en) {
        LivingEntity e = en.e;
        for (ColosseumDef.Affix a : en.affixes) {
            switch (a.id) {
                case "hasted" -> Waves.multiply(e, Attribute.MOVEMENT_SPEED, 1 + a.num("speed", 0.35));
                case "juggernaut" -> {
                    Waves.multiply(e, Attribute.MAX_HEALTH, a.num("health", 1.5));
                    Waves.multiply(e, Attribute.SCALE, a.num("scale", 1.35));
                    Waves.multiply(e, Attribute.MOVEMENT_SPEED, 1 + a.num("speed", -0.1));
                    AttributeInstance kb = e.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
                    if (kb != null) kb.setBaseValue(1);
                    e.setHealth(CFx.maxHealth(e));
                }
                case "shielded" -> {
                    double amount = CFx.maxHealth(e) * a.num("percent", 0.3);
                    AttributeInstance max = e.getAttribute(Attribute.MAX_ABSORPTION);
                    if (max != null) max.setBaseValue(Math.max(max.getBaseValue(), amount));
                    e.setAbsorptionAmount(amount);
                }
                case "burning" -> CFx.effect(e, PotionEffectType.FIRE_RESISTANCE, 20 * 60 * 30, 0);
                default -> { }
            }
        }
        if (en.affixes.isEmpty()) return;
        Component prefix = Component.empty();
        for (ColosseumDef.Affix a : en.affixes) {
            prefix = prefix.append(Component.text(a.name + " ", TextColor.color(CFx.color(a.color, Color.WHITE).asRGB())));
        }
        e.customName(prefix.append(Waves.baseName(e, en.spec.id())));
        e.setCustomNameVisible(true);
    }

    /** Light per-elite behaviour, every 10 ticks. */
    static void tick(Waves.Enemy en, Collection<Player> fighters, ArenaShape shape, long now) {
        LivingEntity e = en.e;
        Location at = e.getLocation();
        for (ColosseumDef.Affix a : en.affixes) {
            switch (a.id) {
                case "frozen_aura" -> {
                    double r = a.num("radius", 4);
                    if (now % 20 == 0) CFx.ringParticle(at.clone().add(0, 0.2, 0), r, 14, Particle.SNOWFLAKE);
                    for (Player p : fighters) {
                        if (p.getWorld() != e.getWorld() || p.getLocation().distanceSquared(at) > r * r) continue;
                        CFx.effect(p, PotionEffectType.SLOWNESS, 30, (int) a.num("amplifier", 0));
                        p.setFreezeTicks(Math.min(p.getMaxFreezeTicks() + 20, p.getFreezeTicks() + (int) a.num("freeze", 30)));
                    }
                }
                case "burning" -> CFx.p(at.clone().add(0, e.getHeight() * 0.6, 0), Particle.FLAME, 2, 0.25, 0.01);
                case "hasted" -> CFx.p(at.clone().add(0, 0.1, 0), Particle.CLOUD, 1, 0.2, 0.01);
                case "vampiric" -> { if (now % 20 == 0) CFx.dust(at.clone().add(0, e.getHeight() + 0.2, 0), Color.fromRGB(0xC2183A), 1.2f, 2, 0.2); }
                case "reflective" -> { if (now % 20 == 0) CFx.p(CFx.center(e), Particle.ENCHANTED_HIT, 3, 0.35, 0.01); }
                case "shielded" -> {
                    AttributeInstance max = e.getAttribute(Attribute.MAX_ABSORPTION);
                    double cap = max == null ? 0 : max.getValue();
                    if (cap > 0 && now - en.lastHurt > (long) a.num("regen_delay", 100) && e.getAbsorptionAmount() < cap) {
                        e.setAbsorptionAmount(Math.min(cap, e.getAbsorptionAmount() + CFx.maxHealth(e) * a.num("regen_percent", 0.04)));
                        CFx.p(CFx.center(e), Particle.WAX_ON, 3, 0.4, 0.01);
                    }
                }
                case "teleporter" -> teleporter(en, a, shape, now);
                case "enraged" -> enrage(en, a);
                case "warded" -> { if (now % 20 == 0) CFx.ring(at.clone().add(0, 0.1, 0), 1.1, 10, Color.fromRGB(0x5A8CFF), 0.9f); }
                case "venomous" -> { if (now % 20 == 0) CFx.p(at.clone().add(0, e.getHeight() * 0.5, 0), Particle.ITEM_SLIME, 2, 0.3, 0.01); }
                case "thundering" -> thunder(en, a, now);
                case "magnetic" -> magnet(en, a, fighters, now);
                case "summoner" -> { if (now % 20 == 0 && !en.summoned) CFx.p(at.clone().add(0, e.getHeight() + 0.3, 0), Particle.WITCH, 3, 0.2, 0.01); }
                default -> { }
            }
        }
    }

    private static void enrage(Waves.Enemy en, ColosseumDef.Affix a) {
        if (en.enraged || en.e.getHealth() > CFx.maxHealth(en.e) * a.num("below", 0.35)) return;
        en.enraged = true;
        en.rage = 1 + a.num("damage", 0.3);
        Waves.multiply(en.e, Attribute.MOVEMENT_SPEED, 1 + a.num("speed", 0.3));
        CFx.p(en.e.getEyeLocation().add(0, 0.4, 0), Particle.ANGRY_VILLAGER, 6, 0.4, 0.01);
        CFx.dust(CFx.center(en.e), Color.fromRGB(0xFF2D2D), 1.8f, 12, 0.5);
        CFx.sound(en.e.getLocation(), Sound.ENTITY_RAVAGER_ROAR, 0.9f, 1.4f);
    }

    /** A crackling ring at a fighter's feet, then a lightning strike there. */
    private static void thunder(Waves.Enemy en, ColosseumDef.Affix a, long now) {
        if (now < en.nextThunder || !(en.e instanceof Mob m) || !(m.getTarget() instanceof Player t)) return;
        en.nextThunder = now + (long) a.num("cooldown", 120);
        Location spot = t.getLocation();
        int tele = (int) a.num("telegraph", 25);
        double r = a.num("radius", 1.8), dmg = a.num("damage", 8) * en.damageMult * en.rage;
        LivingEntity caster = en.e;
        CFx.sound(spot, Sound.BLOCK_BEACON_POWER_SELECT, 0.6f, 1.8f);
        CFx.loop(0, 2, k -> {
            if (k * 2 < tele) {
                CFx.ring(spot.clone().add(0, 0.12, 0), r, 14, Color.fromRGB(0xFFE45A), 1.1f);
                if (k % 3 == 0) CFx.p(spot.clone().add(0, 0.3, 0), Particle.ELECTRIC_SPARK, 6, r * 0.5, 0.05, r * 0.5, 0.05);
                return true;
            }
            spot.getWorld().strikeLightningEffect(spot);
            if (!caster.isValid()) return false;
            for (Player p : spot.getWorld().getPlayers()) {
                if (p.getLocation().distanceSquared(spot) > r * r) continue;
                internal = true;
                try { Damage.deal(caster, p, dmg, DamageType.LIGHTNING_BOLT); } finally { internal = false; }
            }
            return false;
        });
    }

    /** A violet pulse around the elite, then everyone close is yanked toward it. */
    private static void magnet(Waves.Enemy en, ColosseumDef.Affix a, Collection<Player> fighters, long now) {
        if (now < en.nextPull) return;
        double r = a.num("radius", 10);
        Location c = en.e.getLocation();
        boolean anyone = false;
        for (Player p : fighters) if (p.getWorld() == c.getWorld() && p.getLocation().distanceSquared(c) < r * r) anyone = true;
        if (!anyone) return;
        en.nextPull = now + (long) a.num("cooldown", 160);
        int tele = (int) a.num("telegraph", 20);
        double strength = a.num("strength", 1.1);
        List<Player> list = new ArrayList<>(fighters);
        CFx.sound(c, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 1f, 0.6f);
        CFx.loop(0, 2, k -> {
            if (!en.e.isValid()) return false;
            Location cc = en.e.getLocation().add(0, 0.15, 0);
            if (k * 2 < tele) {
                CFx.ring(cc, r * (1 - (k * 2.0 / tele)) + 0.5, 24, Color.fromRGB(0x8A8AFF), 1.2f);
                return true;
            }
            CFx.sound(cc, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.7f, 1.6f);
            for (Player p : list) {
                if (!p.isValid() || p.getWorld() != cc.getWorld() || p.getLocation().distanceSquared(cc) > r * r) continue;
                Vector v = cc.toVector().subtract(p.getLocation().toVector()).setY(0);
                if (v.lengthSquared() < 1) continue;
                p.setVelocity(v.normalize().multiply(strength).setY(0.35));
                CFx.p(CFx.center(p), Particle.REVERSE_PORTAL, 10, 0.3, 0.05);
            }
            return false;
        });
    }

    /** True once when a Summoner drops below its threshold (the run spawns the allies). */
    static boolean summonNow(Waves.Enemy en) {
        ColosseumDef.Affix a = en.affix("summoner");
        if (a == null || en.summoned || en.e.getHealth() > CFx.maxHealth(en.e) * a.num("at", 0.5)) return false;
        en.summoned = true;
        CFx.sound(en.e.getLocation(), Sound.ENTITY_EVOKER_PREPARE_SUMMON, 1f, 0.8f);
        CFx.p(CFx.center(en.e), Particle.WITCH, 30, 0.6, 0.05);
        return true;
    }

    static int summonCount(Waves.Enemy en) {
        ColosseumDef.Affix a = en.affix("summoner");
        return a == null ? 0 : (int) a.num("count", 2);
    }

    /** Damage multiplier for a hit on a Warded elite from {@code distance} blocks away. */
    static double ward(Waves.Enemy en, double distance) {
        ColosseumDef.Affix a = en.affix("warded");
        if (a == null || distance <= a.num("range", 5)) return 1;
        CFx.p(CFx.center(en.e), Particle.ENCHANT, 10, 0.4, 0.3);
        return 1 - a.num("reduction", 0.6);
    }

    private static void teleporter(Waves.Enemy en, ColosseumDef.Affix a, ArenaShape shape, long now) {
        if (en.blinkTo != null) {
            CFx.p(en.blinkTo.clone().add(0, 1, 0), Particle.REVERSE_PORTAL, 12, 0.3, 0.6, 0.3, 0.02);
            if (now >= en.blinkAt) {
                if (shape.inInterior(en.blinkTo)) {
                    CFx.p(CFx.center(en.e), Particle.PORTAL, 30, 0.4, 0.5);
                    en.e.teleport(en.blinkTo);
                    CFx.sound(en.blinkTo, Sound.ENTITY_ENDERMAN_TELEPORT, 1f, 1.2f);
                }
                en.blinkTo = null;
                en.nextBlink = now + (long) a.num("cooldown", 140);
            }
            return;
        }
        if (now < en.nextBlink || !(en.e instanceof Mob m) || !(m.getTarget() instanceof Player t)) return;
        if (t.getLocation().distanceSquared(en.e.getLocation()) < Math.pow(a.num("range", 6), 2)) return;
        Vector back = t.getLocation().getDirection().setY(0);
        if (back.lengthSquared() < 1e-4) back = new Vector(1, 0, 0);
        Location dest = t.getLocation().subtract(back.normalize().multiply(2.5));
        dest.setY(shape.floor + 1);
        if (!shape.inInterior(dest)) return;
        en.blinkTo = dest;
        en.blinkAt = now + (long) a.num("telegraph", 15);
        CFx.sound(dest, Sound.BLOCK_PORTAL_TRIGGER, 0.25f, 2f);
    }

    /** The elite dealt {@code amount} to a fighter. */
    static void onDealt(Waves.Enemy en, Player victim, double amount) {
        ColosseumDef.Affix v = en.affix("vampiric");
        if (v != null) {
            CFx.heal(en.e, amount * v.num("heal_percent", 0.35));
            CFx.dust(CFx.center(victim), Color.fromRGB(0xC2183A), 1.0f, 6, 0.3);
        }
        ColosseumDef.Affix b = en.affix("burning");
        if (b != null) victim.setFireTicks(Math.max(victim.getFireTicks(), (int) (b.num("seconds", 4) * 20)));
        ColosseumDef.Affix p = en.affix("venomous");
        if (p != null) CFx.effect(victim, PotionEffectType.POISON, (int) (p.num("seconds", 4) * 20), (int) p.num("amplifier", 1));
    }

    /** A fighter hit the elite for {@code amount}. */
    static void onHurt(Waves.Enemy en, Player attacker, double amount) {
        ColosseumDef.Affix r = en.affix("reflective");
        if (r == null || attacker == null || amount <= 0) return;
        double back = Math.min(r.num("cap", 8), amount * r.num("percent", 0.15));
        internal = true;
        try {
            Damage.deal(en.e, attacker, back, DamageType.THORNS);
        } finally {
            internal = false;
        }
        CFx.p(CFx.center(attacker), Particle.ENCHANTED_HIT, 6, 0.3, 0.1);
    }

    /** Death effects; returns how many split copies to spawn. */
    static int onDeath(Waves.Enemy en, Collection<Player> fighters) {
        ColosseumDef.Affix x = en.affix("explosive");
        if (x != null && !en.exploded) {
            en.exploded = true;
            explode(en.e.getLocation(), x, en.damageMult * en.rage, fighters);
        }
        ColosseumDef.Affix s = en.affix("splitting");
        return s == null || en.spec.kind() == Waves.Kind.SPLIT ? 0 : (int) s.num("count", 2);
    }

    private static void explode(Location at, ColosseumDef.Affix a, double mult, Collection<Player> fighters) {
        double radius = a.num("radius", 4), dmg = a.num("damage", 10) * mult;
        int fuse = (int) a.num("fuse", 30);
        Location ground = at.clone().add(0, 0.15, 0);
        List<Player> list = new ArrayList<>(fighters);
        CFx.sound(at, Sound.ENTITY_TNT_PRIMED, 1f, 1f);
        CFx.loop(0, 2, t -> {
            if (t * 2 < fuse) {
                CFx.ring(ground, radius, 20, Color.fromRGB(0xFF3B1A), 1.3f);
                if (t % 3 == 0) CFx.ring(ground, radius * (t * 2.0 / fuse), 10, Color.fromRGB(0xFFB21A), 1.0f);
                return true;
            }
            CFx.p(at.clone().add(0, 0.5, 0), Particle.EXPLOSION_EMITTER, 1, 0, 0);
            CFx.sound(at, Sound.ENTITY_GENERIC_EXPLODE, 1.2f, 0.9f);
            DamageSource src = DamageSource.builder(DamageType.EXPLOSION).withDamageLocation(at).build();
            for (Player p : list) {
                if (!p.isValid() || p.getWorld() != at.getWorld() || p.getLocation().distanceSquared(at) > radius * radius) continue;
                internal = true;
                try {
                    p.damage(dmg, src);
                } finally {
                    internal = false;
                }
                Damage.knock(p, at, 0.9, 0.45);
            }
            return false;
        });
    }
}
