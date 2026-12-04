package dk.ondskabensherre.eventyr.gadget;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import dk.ondskabensherre.eventyr.util.ActionBar;
import dk.ondskabensherre.eventyr.util.Damage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A hidden power mode. A player carrying three chainsaws at once who presses Sneak + F with one in hand wakes the
 * "Sawbound" form: after a 1.5 s revving wind-up, saw bars slide out of both forearms and the head is swallowed by
 * a roaring saw housing (display entities that follow the body, seen by everyone; the head piece is hidden from the
 * wearer so it never blocks the view). Then, for 15-23 s depending on the saws carried: a shredding aura, faster
 * and tougher movement, harder melee hits, a stronger grind with no heat, a rip dash on any chainsaw (sneak +
 * right-click) and kills that feed the timer. It ends with the engine sputtering out and a long cooldown.
 * Nothing about it is shown in item lore or on the wiki.
 */
final class Sawbound {
    private Sawbound() {}

    private static final String COOLDOWN_KEY = "gadget:sawbound";
    private static final int COOLDOWN = 3600;
    private static final int WINDUP = 30;
    private static final int MAX_BONUS = 100;
    private static final Color EMBER = Color.fromRGB(0xFF5A1E);

    private static final class Form {
        final Player p;
        final double tier;
        final int duration;
        ItemDisplay head, left, right;
        long endsAt = Long.MAX_VALUE;
        int bonus;
        boolean over;

        Form(Player p, double tier) {
            this.p = p;
            this.tier = tier;
            this.duration = 300 + (int) Math.round(tier * 20);
        }
    }

    private static final Map<UUID, Form> ACTIVE = new HashMap<>();

    static boolean active(Player p) {
        Form f = ACTIVE.get(p.getUniqueId());
        return f != null && !f.over && GFx.now() < f.endsAt;
    }

    /** Average tier of the three best chainsaws carried, or -1 if fewer than three are carried. */
    private static double carried(Player p) {
        List<Integer> tiers = new ArrayList<>();
        for (ItemStack s : p.getInventory().getContents()) {
            String id = ItemModule.idOf(s);
            if (id == null || !Kit.CHAINSAWS.contains(id)) continue;
            ItemDef d = ItemModule.defOf(s);
            for (int i = 0; i < s.getAmount(); i++) tiers.add(d == null ? 2 : d.tier);
        }
        if (tiers.size() < 3) return -1;
        tiers.sort((a, b) -> b - a);
        return (tiers.get(0) + tiers.get(1) + tiers.get(2)) / 3.0;
    }

    /**
     * Sneak + F with a chainsaw in hand. Returns true if the key press belongs to the form (the swap is cancelled);
     * with fewer than three chainsaws nothing happens and the swap goes through as normal.
     */
    static boolean trigger(Player p) {
        double tier = carried(p);
        if (tier < 0) return false;
        if (ACTIVE.containsKey(p.getUniqueId())) return true;
        long cd = GFx.cooldown(p, COOLDOWN_KEY);
        if (cd > 0) {
            Location l = GFx.hand(p, 0.6);
            GFx.sound(l, Sound.BLOCK_FIRE_EXTINGUISH, 0.5f, 0.7f);
            GFx.sound(l, Sound.UI_STONECUTTER_TAKE_RESULT, 0.6f, 0.5f);
            l.getWorld().spawnParticle(Particle.SMOKE, l, 6, 0.1, 0.1, 0.1, 0.02);
            GFx.bar(p, "The engine coughs and dies · " + GFx.secs(cd), 0xB06050);
            return true;
        }
        start(p, tier);
        return true;
    }

    private static void start(Player p, double tier) {
        Form f = new Form(p, tier);
        ACTIVE.put(p.getUniqueId(), f);
        GFx.effect(p, PotionEffectType.SLOWNESS, WINDUP, 4);
        Location at = p.getLocation();
        GFx.sound(at, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 1.2f, 0.7f);
        GFx.sound(at, Sound.BLOCK_PISTON_EXTEND, 1f, 0.5f);
        GFx.loop(0, 1, t -> {
            if (f.over || !p.isOnline() || p.isDead()) return false;
            if (t < WINDUP) {
                windup(f, t);
                return true;
            }
            if (t == WINDUP) {
                awaken(f);
                return true;
            }
            if (GFx.now() >= f.endsAt) return false;
            live(f, t - WINDUP);
            return true;
        }, () -> end(f));
    }

    // ------------------------------------------------------------------ phases

    /** Telegraph: the engine catches and climbs, sparks spiral up the body, the bars slide out. */
    private static void windup(Form f, int t) {
        Player p = f.p;
        Location base = p.getLocation();
        float k = t / (float) WINDUP;
        if (t % 3 == 0) GFx.sound(base, Sound.UI_STONECUTTER_TAKE_RESULT, 0.9f, 0.5f + k * 1.4f);
        if (t % 5 == 0) GFx.sound(base, Sound.BLOCK_GRINDSTONE_USE, 0.6f, 0.6f + k);
        if (t == 14) GFx.sound(base, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 1.2f, 1.2f);
        for (int s = 0; s < 2; s++) {
            double a = t * 0.55 + s * Math.PI;
            double r = 0.9 - k * 0.3;
            Location pt = base.clone().add(Math.cos(a) * r, 0.1 + k * 1.9, Math.sin(a) * r);
            pt.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, pt, 2, 0.02, 0.02, 0.02, 0.02);
            if (t % 2 == 0) GFx.dust(pt, EMBER, 0.9f, 1, 0.02);
        }
        if (t % 4 == 0) base.getWorld().spawnParticle(Particle.LARGE_SMOKE, back(p, 0.35), 2, 0.08, 0.08, 0.08, 0.02);
        if (t == 8) spawnRig(f);
        if (t >= 8) pose(f, Math.min(1f, (t - 8) / 18f));
    }

    /** Impact: the roar, a shredding shockwave, the title, the buffs. */
    private static void awaken(Form f) {
        Player p = f.p;
        pose(f, 1f);
        f.endsAt = GFx.now() + f.duration;
        Location c = p.getLocation().add(0, 1, 0);
        GFx.sound(c, Sound.ENTITY_RAVAGER_ROAR, 1.6f, 0.7f);
        GFx.sound(c, Sound.ENTITY_GENERIC_EXPLODE, 0.7f, 0.8f);
        GFx.sound(c, Sound.BLOCK_ANVIL_LAND, 0.6f, 0.5f);
        c.getWorld().spawnParticle(Particle.EXPLOSION, c, 1, 0, 0, 0, 0);
        for (int i = 0; i < 28; i++) {
            double a = Math.PI * 2 * i / 28;
            Location pt = c.clone().add(Math.cos(a) * 3.0, -0.6, Math.sin(a) * 3.0);
            pt.getWorld().spawnParticle(i % 2 == 0 ? Particle.SWEEP_ATTACK : Particle.CRIT, pt, 1, 0, 0, 0, 0);
            GFx.dust(pt, EMBER, 1.4f, 1, 0.1);
        }
        c.getWorld().spawnParticle(Particle.LARGE_SMOKE, c, 18, 0.6, 0.4, 0.6, 0.06);
        for (LivingEntity e : GFx.foes(p, c, 6)) {
            Damage.deal(p, e, 4 + f.tier);
            Damage.knock(e, c, 1.3, 0.5);
            e.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, e.getLocation().add(0, 1, 0), 10, 0.3, 0.4, 0.3, 0.3);
        }
        p.showTitle(Title.title(Component.text("SAWBOUND", TextColor.color(0xFF3A2A)).decorate(TextDecoration.BOLD),
                Component.text("The engine wakes. It is hungry.", TextColor.color(0xD8B0A0)),
                Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(1600), Duration.ofMillis(500))));
        GFx.effect(p, PotionEffectType.SPEED, f.duration, 1);
        GFx.effect(p, PotionEffectType.RESISTANCE, f.duration, 0);
        GFx.effect(p, PotionEffectType.JUMP_BOOST, f.duration, 0);
    }

    /** Every tick while awake: follow the body, the shredding aura, exhaust, the engine note, the timer. */
    private static void live(Form f, int t) {
        Player p = f.p;
        pose(f, 1f);
        Location c = p.getLocation().add(0, 1, 0);
        if (t % 5 == 0) {
            double dmg = 1.5 + f.tier * 0.5;
            int hits = 0;
            for (LivingEntity e : GFx.foes(p, c, 2.4)) {
                Damage.deal(p, e, dmg);
                Location h = e.getLocation().add(0, e.getHeight() * 0.5, 0);
                h.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, h, 4, 0.2, 0.3, 0.2, 0.2);
                h.getWorld().spawnParticle(Particle.CRIT, h, 3, 0.2, 0.3, 0.2, 0.2);
                if (++hits >= 6) break;
            }
            if (hits > 0) GFx.sound(c, Sound.BLOCK_GRINDSTONE_USE, 0.8f, 1.5f);
            long left = f.endsAt - GFx.now();
            int seg = (int) Math.ceil(10.0 * left / (f.duration + f.bonus));
            ActionBar.hud(p, Component.text("SAWBOUND  ", TextColor.color(0xFF3A2A)).decorate(TextDecoration.BOLD)
                    .append(Component.text("|".repeat(Math.max(0, seg)), TextColor.color(0xFF7A3A)).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("|".repeat(Math.max(0, 10 - seg)), TextColor.color(0x3A3A3A)).decoration(TextDecoration.BOLD, false))
                    .append(Component.text("  " + GFx.secs(left), TextColor.color(0xD8B0A0)).decoration(TextDecoration.BOLD, false)));
        }
        if (t % 3 == 0) {
            for (int side = -1; side <= 1; side += 2) {
                Location tip = local(p, side * 0.55, p.getEyeHeight() - 1.0, 1.3, p.getBodyYaw());
                tip.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, tip, 1, 0.05, 0.05, 0.05, 0.08);
            }
        }
        if (t % 6 == 0) c.getWorld().spawnParticle(Particle.LARGE_SMOKE, back(p, 0.4), 1, 0.05, 0.05, 0.05, 0.03);
        if (t % 8 == 0) GFx.sound(c, Sound.UI_STONECUTTER_TAKE_RESULT, 0.5f, 0.7f + GFx.rnd().nextFloat() * 0.2f);
        if (t % 30 == 0) GFx.sound(c, Sound.ENTITY_BEE_LOOP_AGGRESSIVE, 1f, 0.9f);
    }

    private static void end(Form f) {
        ACTIVE.remove(f.p.getUniqueId(), f);
        boolean wasAwake = f.endsAt != Long.MAX_VALUE;
        f.over = true;
        Player p = f.p;
        if (p.isOnline()) {
            for (Player near : p.getWorld().getPlayers()) {
                if (near.getLocation().distanceSquared(p.getLocation()) < 48 * 48) near.stopSound(Sound.ENTITY_BEE_LOOP_AGGRESSIVE, SoundCategory.PLAYERS);
            }
            if (wasAwake) {
                for (PotionEffectType t : new PotionEffectType[]{PotionEffectType.SPEED, PotionEffectType.RESISTANCE, PotionEffectType.JUMP_BOOST}) {
                    var e = p.getPotionEffect(t);
                    if (e != null && e.getDuration() <= f.duration + MAX_BONUS) p.removePotionEffect(t);
                }
                GFx.effect(p, PotionEffectType.SLOWNESS, 60, 0);
            }
            Location c = p.getLocation().add(0, 1, 0);
            GFx.sound(c, Sound.BLOCK_PISTON_CONTRACT, 1f, 0.5f);
            GFx.sound(c, Sound.BLOCK_FIRE_EXTINGUISH, 0.8f, 0.6f);
            c.getWorld().spawnParticle(Particle.LARGE_SMOKE, c, 14, 0.4, 0.5, 0.4, 0.03);
            if (wasAwake) GFx.bar(p, "The engine sputters out.", 0xB09080);
            GFx.setCooldown(p, COOLDOWN_KEY, wasAwake ? COOLDOWN : COOLDOWN / 6);
        }
        retract(f);
    }

    /** Kills feed the engine: +1 s each, at most +5 s per form. */
    static void fed(Player p) {
        Form f = ACTIVE.get(p.getUniqueId());
        if (f == null || f.over || f.endsAt == Long.MAX_VALUE || f.bonus >= MAX_BONUS) return;
        f.bonus += 20;
        f.endsAt += 20;
        Location c = p.getLocation().add(0, 1.2, 0);
        GFx.dust(c, EMBER, 1.6f, 8, 0.4);
        GFx.sound(c, Sound.BLOCK_GRINDSTONE_USE, 0.9f, 0.8f);
    }

    /** Harder melee hits while the form is awake. */
    static double meleeMultiplier(Player p) {
        return active(p) ? 1.5 : 1.0;
    }

    /** Average saw tier of an awake form (for its rip dash), or -1. */
    static double tier(Player p) {
        Form f = ACTIVE.get(p.getUniqueId());
        return f == null || !active(p) ? -1 : f.tier;
    }

    /** Ends the form at once (death, quit, world change, disable). */
    static void stop(Player p) {
        Form f = ACTIVE.get(p.getUniqueId());
        if (f != null) f.over = true;     // the form's own loop ends on its next tick and cleans up
    }

    static void shutdown() {
        for (Form f : new ArrayList<>(ACTIVE.values())) {
            f.over = true;
            GFx.kill(f.head);
            GFx.kill(f.left);
            GFx.kill(f.right);
        }
        ACTIVE.clear();
    }

    // ------------------------------------------------------------------ the rig

    private static void spawnRig(Form f) {
        Player p = f.p;
        Location at = p.getLocation();
        at.setPitch(0);
        f.head = GFx.itemDisplay(at, GFx.model("rig_sawhead"), 0.01f);
        f.left = GFx.itemDisplay(at, GFx.model("rig_sawblade"), 0.01f);
        f.right = GFx.itemDisplay(at, GFx.model("rig_sawblade"), 0.01f);
        for (ItemDisplay d : new ItemDisplay[]{f.head, f.left, f.right}) {
            d.setViewRange(1.0f);
            d.setInterpolationDuration(1);
        }
        p.hideEntity(Eventyr.get(), f.head);   // the wearer would see the inside of the housing
        Location hand = GFx.hand(p, 0.4);
        GFx.sound(hand, Sound.ITEM_ARMOR_EQUIP_NETHERITE, 1f, 0.6f);
        GFx.sound(hand, Sound.BLOCK_CHAIN_PLACE, 1f, 0.6f);
    }

    /**
     * Places the rig on the body. Blades ride the forearms (body yaw), pointing forward and a little down and out;
     * the head piece follows the head (head yaw, pitch around the neck). {@code grow} slides the bars out (0..1).
     */
    private static void pose(Form f, float grow) {
        Player p = f.p;
        if (f.head == null) return;
        Location base = p.getLocation();
        float body = p.getBodyYaw();
        float eye = (float) p.getEyeHeight();
        Location bodyLoc = base.clone();
        bodyLoc.setYaw(body);
        bodyLoc.setPitch(0);
        float g = grow * grow * (3 - 2 * grow);       // smoothstep
        set(f.right, bodyLoc, new Vector3f(-0.40f, eye - 0.72f, 0.02f),
                new Quaternionf().rotateY(-0.14f).rotateX(0.22f), new Vector3f(1f, 1f, Math.max(0.01f, g)));
        set(f.left, bodyLoc, new Vector3f(0.40f, eye - 0.72f, 0.02f),
                new Quaternionf().rotateY(0.14f).rotateX(0.22f), new Vector3f(1f, 1f, Math.max(0.01f, g)));
        Location headLoc = base.clone();
        headLoc.setPitch(0);
        Quaternionf hq = new Quaternionf().rotateX((float) Math.toRadians(base.getPitch()));
        Vector3f neck = new Vector3f(0, eye - 0.24f, 0).add(hq.transform(new Vector3f(0, 0.24f, 0)));
        float hs = 0.2f + 0.8f * g;
        set(f.head, headLoc, neck, hq, new Vector3f(hs));
    }

    private static void set(ItemDisplay d, Location at, Vector3f translation, Quaternionf rotation, Vector3f scale) {
        if (d == null || !d.isValid()) return;
        if (!d.getWorld().equals(at.getWorld())) return;
        d.teleport(at);
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(1);
        d.setTransformation(new Transformation(translation, rotation, scale, GFx.flip()));
    }

    /** The bars slide back in and the housing shrinks away, then the rig is removed. */
    private static void retract(Form f) {
        ItemDisplay[] all = {f.head, f.left, f.right};
        for (ItemDisplay d : all) {
            if (d == null || !d.isValid()) continue;
            Transformation tr = d.getTransformation();
            Vector3f s = new Vector3f(tr.getScale());
            if (d == f.head) s.mul(0.05f);
            else s.z = 0.01f;
            GFx.morph(d, tr.getTranslation(), tr.getLeftRotation(), s, 6);
        }
        GFx.later(7, () -> {
            for (ItemDisplay d : all) GFx.kill(d);
        });
    }

    // ------------------------------------------------------------------ body-space helpers

    /** World point of a body-local offset (x = left, y = up, z = forward) for body yaw {@code yaw}. */
    private static Location local(Player p, double x, double y, double z, float yaw) {
        double r = Math.toRadians(yaw);
        Vector left = new Vector(Math.cos(r), 0, Math.sin(r));
        Vector fwd = new Vector(-Math.sin(r), 0, Math.cos(r));
        return p.getLocation().add(left.multiply(x)).add(fwd.multiply(z)).add(0, y, 0);
    }

    private static Location back(Player p, double out) {
        return local(p, 0, p.getEyeHeight() - 0.35, -out, p.getBodyYaw());
    }
}
