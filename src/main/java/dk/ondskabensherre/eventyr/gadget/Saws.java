package dk.ondskabensherre.eventyr.gadget;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.util.Damage;
import dk.ondskabensherre.eventyr.util.Targets;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Machine chainsaws. Grind (signature, right-click held): after a short spin-up the saw chews through up to N enemies
 * in front every few ticks (damage, sparks, dragged onto the bar, slowed) while the wielder is slowed and the engine
 * heats. Breaking a log fells the whole tree through the library treecap in chainsaw style. Rip (sneak + right-click,
 * Thousandtooth or any chainsaw while transformed): a wind-up, then a dash that grinds everything along the path.
 */
final class Saws {
    private Saws() {}

    /** Ticks between the repeated use packets a client sends while right-click is held (4) plus leniency. */
    static final int HOLD_GAP = 7;
    private static final NamespacedKey SLOW = Keys.key("gadget_grind_slow");

    private static final class Grind {
        final String item, sig;
        long lastPress;
        final Map<UUID, Integer> bites = new HashMap<>();

        Grind(String item, String sig) { this.item = item; this.sig = sig; }
    }

    private static final Map<UUID, Grind> GRINDS = new HashMap<>();

    static boolean grinding(Player p) {
        return GRINDS.containsKey(p.getUniqueId());
    }

    // ------------------------------------------------------------------ grind

    /** Signature handler: every repeat click while held lands here. */
    static boolean grind(AbilityContext ctx) {
        Player p = ctx.player();
        if (p == null || ctx.def() == null) return false;
        String item = ctx.def().id;
        String sig = Kit.SAWS.get(item);
        if (sig == null) return false;
        press(p, item, sig);
        return true;
    }

    /** A right-click (item use or a click on an entity) with a chainsaw: start or keep the grind going. */
    static void press(Player p, String item, String sig) {
        Grind g = GRINDS.get(p.getUniqueId());
        if (g != null && g.item.equals(item)) {
            g.lastPress = GFx.now();
            return;
        }
        long jam = Engine.jammed(p, item);
        if (jam > 0) {
            if (GFx.now() % 10 == 0) GFx.sound(p.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.4f, 1.6f);
            GFx.bar(p, "The engine is jammed · " + GFx.secs(jam), 0xFF8A5A);
            return;
        }
        Grind ng = new Grind(item, sig);
        ng.lastPress = GFx.now();
        GRINDS.put(p.getUniqueId(), ng);
        run(p, ng);
    }

    private static void run(Player p, Grind g) {
        JsonObject params = GFx.params(g.sig);
        double damage = num(params, "damage", 2);
        int interval = (int) Math.max(2, num(params, "interval", 4));
        double reach = num(params, "reach", 3);
        int maxTargets = (int) Math.max(1, num(params, "targets", 2));
        int spin = (int) Math.max(0, num(params, "spinup", 8));
        double heatHit = num(params, "heat_per_hit", 5);
        double cool = num(params, "cool_per_second", 14);
        int jamTicks = (int) num(params, "jam_ticks", 60);
        double bleed = num(params, "bleed_damage", 0);
        boolean water = "tidegnaw_grind".equals(g.sig);
        slow(p, true);
        Location start = GFx.hand(p, 0.8);
        GFx.sound(start, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 0.9f, 1.4f);
        GFx.sound(start, Sound.BLOCK_PISTON_EXTEND, 0.5f, 1.6f);
        int[] since = {0};
        GFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead() || !GFx.holds(p, g.item) || GRINDS.get(p.getUniqueId()) != g) return false;
            long now = GFx.now();
            if (now - g.lastPress > HOLD_GAP) return false;
            Location bar = GFx.hand(p, 1.1);
            boolean sawbound = Sawbound.active(p);
            if (t < spin) {                                       // telegraph: the engine catches and climbs
                if (t % 2 == 0) GFx.sound(bar, Sound.UI_STONECUTTER_TAKE_RESULT, 0.6f, 0.5f + t * 0.12f);
                bar.getWorld().spawnParticle(Particle.SMOKE, GFx.hand(p, 0.4), 2, 0.05, 0.05, 0.05, 0.02);
                return true;
            }
            // idle chatter: sparks off the chain, exhaust, the engine note
            if (t % 2 == 0) bar.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, bar, 1, 0.15, 0.1, 0.15, 0.1);
            if (t % 6 == 0) GFx.p(GFx.hand(p, 0.3), Particle.SMOKE, 2, 0.05, 0.02);
            if (t % 4 == 0) GFx.sound(bar, Sound.UI_STONECUTTER_TAKE_RESULT, 0.55f, 0.75f + GFx.rnd().nextFloat() * 0.25f);
            if (t % 40 == 0) GFx.sound(bar, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 0.8f, sawbound ? 1.1f : 1.5f);
            if (++since[0] < interval) return true;
            since[0] = 0;
            double mul = sawbound ? 1.6 : 1.0;
            double r = reach + (sawbound ? 0.8 : 0);
            int n = maxTargets + (sawbound ? 2 : 0);
            List<LivingEntity> hit = targets(p, r, n);
            if (hit.isEmpty()) {
                if (!sawbound && Engine.add(p, g.item, heatHit * 0.3, cool, jamTicks, false)) return false;
                return true;
            }
            p.swingMainHand();
            Location contact = null;
            for (LivingEntity e : hit) {
                Location c = e.getLocation().add(0, e.getHeight() * 0.55, 0);
                contact = c;
                Damage.deal(p, e, damage * mul);
                // dragged onto the bar: pulled toward a point just in front of the wielder
                Vector to = p.getLocation().toVector().add(GFx.flat(p).multiply(1.4)).subtract(e.getLocation().toVector());
                if (to.lengthSquared() > 0.25) e.setVelocity(e.getVelocity().multiply(0.3).add(to.normalize().multiply(0.18)).setY(Math.min(0.1, e.getVelocity().getY())));
                GFx.effect(e, PotionEffectType.SLOWNESS, 12, water ? 1 : 0);
                c.getWorld().spawnParticle(Particle.CRIT, c, 6, 0.2, 0.25, 0.2, 0.35);
                c.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, c, 4, 0.15, 0.2, 0.15, 0.25);
                if (water) c.getWorld().spawnParticle(Particle.SPLASH, c, 8, 0.25, 0.3, 0.25, 0.1);
                if (bleed > 0 || sawbound) {
                    int bites = g.bites.merge(e.getUniqueId(), 1, Integer::sum);
                    if (bites % 3 == 0) bleed(p, e, Math.max(bleed, sawbound ? 1.5 : 0), 4);
                }
            }
            if (contact != null) {
                GFx.sound(contact, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f, 0.6f + GFx.rnd().nextFloat() * 0.2f);
                GFx.sound(contact, Sound.BLOCK_GRINDSTONE_USE, 0.7f, 1.3f + GFx.rnd().nextFloat() * 0.3f);
            }
            p.getInventory().getItemInMainHand().damage(1, p);
            if (!sawbound && Engine.add(p, g.item, heatHit, cool, jamTicks, false)) return false;
            return true;
        }, () -> {
            if (GRINDS.get(p.getUniqueId()) == g) GRINDS.remove(p.getUniqueId());
            if (GRINDS.containsKey(p.getUniqueId())) return;     // switched saws: the new grind carries on
            slow(p, false);
            if (p.isOnline()) {
                stopRev(p);
                Location l = GFx.hand(p, 0.5);
                GFx.sound(l, Sound.BLOCK_PISTON_CONTRACT, 0.5f, 0.7f);
                l.getWorld().spawnParticle(Particle.SMOKE, l, 6, 0.1, 0.1, 0.1, 0.03);
            }
        });
    }

    private static List<LivingEntity> targets(Player p, double reach, int max) {
        Set<LivingEntity> set = new HashSet<>();
        List<LivingEntity> out = new ArrayList<>();
        LivingEntity look = Targets.looking(p, reach + 0.5);
        if (look != null && GFx.foe(p, look)) { out.add(look); set.add(look); }
        for (LivingEntity e : Targets.cone(p, reach, 95)) {
            if (out.size() >= max) break;
            if (set.contains(e) || !GFx.foe(p, e)) continue;
            out.add(e);
            set.add(e);
        }
        return out;
    }

    private static void slow(Player p, boolean on) {
        AttributeInstance a = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (a == null) return;
        a.removeModifier(SLOW);
        if (on) a.addTransientModifier(new AttributeModifier(SLOW, -0.25, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private static void stopRev(Player p) {
        for (Player near : p.getWorld().getPlayers()) {
            if (near.getLocation().distanceSquared(p.getLocation()) < 40 * 40) near.stopSound(Sound.ENTITY_BEE_LOOP_AGGRESSIVE, SoundCategory.PLAYERS);
        }
    }

    /** Damage over time: {@code perSecond} every second for {@code seconds}, with dark red drips. */
    static void bleed(Player p, LivingEntity e, double perSecond, int seconds) {
        if (perSecond <= 0) return;
        Color red = Color.fromRGB(0x8A0F14);
        GFx.loop(20, 20, i -> {
            if (!e.isValid() || e.isDead() || i >= seconds || !p.isOnline() || !GFx.foe(p, e)) return false;   // e.g. PvP turned off
            Damage.deal(p, e, perSecond);
            GFx.dust(e.getLocation().add(0, e.getHeight() * 0.6, 0), red, 1.1f, 5, 0.25);
            return true;
        }, null);
    }

    // ------------------------------------------------------------------ felling

    /** Breaking a log with one of our chainsaws fells the tree, leaves too, through the library treecap. */
    static void fell(Player p, ItemDef def, BlockBreakEvent e) {
        if (!org.bukkit.Tag.LOGS.isTagged(e.getBlock().getType())) return;
        AbilityModule m = AbilityModule.get();
        if (m == null) return;
        AbilityRef ref = new AbilityRef();
        ref.id = "treecap";
        ref.trigger = "on_break";
        ref.cooldown = 0;
        ref.params = new JsonObject();
        ref.params.addProperty("max", (int) GFx.param(Kit.SAWS.get(def.id), "fell_max", 96));
        ref.params.addProperty("style", "chainsaw");
        m.fire(p, ref, "on_break", p.getInventory().getItemInMainHand(), def, null, e, null);
    }

    // ------------------------------------------------------------------ rip

    /**
     * Sneak + right-click: wind-up, then a dash grinding everything along the path once.
     * @return true if the click was used (ready or not: the player meant this move)
     */
    static boolean rip(Player p, String item, double distance, double damage, int cooldown, boolean heat) {
        String key = item + ":rip";
        long cd = GFx.cooldown(p, key);
        if (cd > 0) {
            GFx.bar(p, "Rip · " + GFx.secs(cd), 0xFF9A7A);
            return false;
        }
        if (Engine.jammed(p, item) > 0) {
            GFx.bar(p, "The engine is jammed", 0xFF8A5A);
            return true;
        }
        GFx.setCooldown(p, key, cooldown);
        if (heat) Engine.add(p, item, 25, GFx.param(Kit.SAWS.getOrDefault(item, ""), "cool_per_second", 20),
                (int) GFx.param(Kit.SAWS.getOrDefault(item, ""), "jam_ticks", 50), false);
        Vector dir = GFx.flat(p);
        int dashTicks = 8;
        double speed = Math.max(0.6, Math.min(2.2, distance / dashTicks));
        Set<UUID> struck = new HashSet<>();
        GFx.effect(p, PotionEffectType.SLOWNESS, 6, 4);
        GFx.loop(0, 1, t -> {
            if (!p.isOnline() || p.isDead()) return false;
            Location at = p.getLocation().add(0, 0.9, 0);
            if (t < 6) {                                    // wind-up: the engine screams, sparks pour off the chain
                GFx.sound(at, Sound.UI_STONECUTTER_TAKE_RESULT, 0.8f, 0.9f + t * 0.18f);
                if (t == 0) GFx.sound(at, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 1f, 2f);
                at.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, GFx.hand(p, 1.0), 5, 0.2, 0.1, 0.2, 0.25);
                return true;
            }
            int k = t - 6;
            if (k >= dashTicks) return false;
            if (k == 0) {
                GFx.sound(at, Sound.ENTITY_RAVAGER_ATTACK, 0.9f, 1.3f);
                GFx.sound(at, Sound.ITEM_TRIDENT_RIPTIDE_2, 0.8f, 1.2f);
            }
            p.setVelocity(dir.clone().multiply(speed).setY(Math.max(-0.2, Math.min(0.12, p.getVelocity().getY()))));
            p.setFallDistance(0);
            at.getWorld().spawnParticle(Particle.SWEEP_ATTACK, at.clone().add(dir.clone().multiply(0.8)), 1, 0, 0, 0, 0);
            at.getWorld().spawnParticle(Particle.CRIT, at, 6, 0.3, 0.3, 0.3, 0.2);
            for (LivingEntity e : GFx.foes(p, at.clone().add(dir.clone().multiply(0.6)), 2.0)) {
                if (!struck.add(e.getUniqueId())) continue;
                Damage.deal(p, e, damage);
                Vector side = new Vector(-dir.getZ(), 0, dir.getX());
                if (side.dot(e.getLocation().toVector().subtract(p.getLocation().toVector())) < 0) side.multiply(-1);
                e.setVelocity(side.multiply(0.9).setY(0.45));
                Location c = e.getLocation().add(0, e.getHeight() / 2, 0);
                c.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, c, 14, 0.3, 0.4, 0.3, 0.4);
                c.getWorld().spawnParticle(Particle.DAMAGE_INDICATOR, c, 4, 0.2, 0.3, 0.2, 0.1);
                GFx.sound(c, Sound.BLOCK_GRINDSTONE_USE, 1f, 1.6f);
                GFx.sound(c, Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.9f, 0.7f);
            }
            return true;
        }, () -> {
            if (!p.isOnline()) return;
            stopRev(p);
            Location l = p.getLocation().add(0, 0.5, 0);
            l.getWorld().spawnParticle(Particle.LARGE_SMOKE, l, 8, 0.4, 0.2, 0.4, 0.02);
            l.getWorld().spawnParticle(Particle.BLOCK, l, 16, 0.5, 0.1, 0.5, 0, Material.IRON_BLOCK.createBlockData());
            GFx.sound(l, Sound.BLOCK_ANVIL_LAND, 0.5f, 1.4f);
            p.setVelocity(p.getVelocity().multiply(0.3));
        });
        return true;
    }

    private static double num(JsonObject o, String k, double d) {
        var e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : d;
    }

    static void shutdown() {
        for (UUID id : new ArrayList<>(GRINDS.keySet())) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) slow(p, false);
        }
        GRINDS.clear();
    }

    static void forget(Player p) {
        GRINDS.remove(p.getUniqueId());
        slow(p, false);
    }
}
