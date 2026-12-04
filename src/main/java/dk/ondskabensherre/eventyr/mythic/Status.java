package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.util.Damage;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Status marks the mythics put on their victims: Condemned (Starwarden's Verdict), Venom (Serpentcoil) and holds
 * (roots and time freezes). Each lives only while it is active; the per-tick work is proportional to marked targets.
 */
final class Status {
    private Status() {}

    private static final NamespacedKey ROOT = Keys.key("mythic_root");

    private static final class Mark {
        final LivingEntity target;
        UUID caster;
        int stacks;
        long until;
        Cine.Cast cast;

        Mark(LivingEntity target) {
            this.target = target;
        }
    }

    private static final class Hold {
        final LivingEntity target;
        long until;
        boolean wasAware;
        boolean noAi;

        Hold(LivingEntity target) {
            this.target = target;
        }
    }

    private static final Map<UUID, Mark> CONDEMN = new HashMap<>();
    private static final Map<UUID, Mark> VENOM = new HashMap<>();
    private static final Map<UUID, Hold> HOLDS = new HashMap<>();

    static long now() {
        return Bukkit.getCurrentTick();
    }

    // ------------------------------------------------------------------ condemn

    static void condemn(Player caster, LivingEntity t) {
        Mark m = CONDEMN.computeIfAbsent(t.getUniqueId(), u -> new Mark(t));
        if (!caster.getUniqueId().equals(m.caster)) m.stacks = 0;
        m.caster = caster.getUniqueId();
        m.stacks = Math.min(3, m.stacks + 1);
        m.until = now() + 160;
    }

    static int condemned(Player caster, LivingEntity t) {
        Mark m = CONDEMN.get(t.getUniqueId());
        return m == null || !caster.getUniqueId().equals(m.caster) || m.until < now() ? 0 : m.stacks;
    }

    static int consumeCondemn(Player caster, LivingEntity t) {
        int n = condemned(caster, t);
        if (n > 0) CONDEMN.remove(t.getUniqueId());
        return n;
    }

    // ------------------------------------------------------------------ venom

    static void venom(Player caster, LivingEntity t, int add) {
        venom(caster, t, add, Cine.currentCast());
    }

    static void venom(Player caster, LivingEntity t, int add, Cine.Cast origin) {
        Mark m = VENOM.computeIfAbsent(t.getUniqueId(), u -> new Mark(t));
        if (m.cast == null || m.until < now() || !caster.getUniqueId().equals(m.caster)) {
            m.stacks = 0;
            m.cast = new Cine.Cast(caster, false);
        }
        if (origin != null) m.cast = origin;
        m.caster = caster.getUniqueId();
        m.stacks = Math.min(5, m.stacks + add);
        m.until = now() + 120;
    }

    static int venom(LivingEntity t) {
        Mark m = VENOM.get(t.getUniqueId());
        return m == null || m.until < now() ? 0 : m.stacks;
    }

    static int consumeVenom(LivingEntity t) {
        int n = venom(t);
        VENOM.remove(t.getUniqueId());
        return n;
    }

    // ------------------------------------------------------------------ holds

    /** Roots {@code t} in place for {@code ticks}; {@code noAi} also stops a mob from thinking (time freeze). */
    static void hold(LivingEntity t, int ticks, boolean noAi) {
        Hold h = HOLDS.get(t.getUniqueId());
        if (h == null) {
            h = new Hold(t);
            HOLDS.put(t.getUniqueId(), h);
            if (t instanceof Mob mob) {
                h.wasAware = mob.isAware();
                h.noAi = noAi;
                if (noAi) mob.setAware(false);
            }
            if (t instanceof Player) MFx.mod(t, Attribute.JUMP_STRENGTH, ROOT, -1, AttributeModifier.Operation.ADD_NUMBER);
        } else if (noAi && !h.noAi && t instanceof Mob mob) {
            h.noAi = true;
            mob.setAware(false);
        }
        h.until = Math.max(h.until, now() + ticks);
        t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, ticks + 2, 6, false, false, false));
    }

    static boolean held(LivingEntity t) {
        Hold h = HOLDS.get(t.getUniqueId());
        return h != null && h.until >= now();
    }

    private static void release(Hold h) {
        LivingEntity t = h.target;
        if (t instanceof Mob mob && h.noAi) mob.setAware(h.wasAware);
        if (t instanceof Player) MFx.unmod(t, Attribute.JUMP_STRENGTH, ROOT);
        t.removePotionEffect(PotionEffectType.SLOWNESS);
    }

    // ------------------------------------------------------------------ tick

    static void tick(long t) {
        for (Iterator<Mark> it = CONDEMN.values().iterator(); it.hasNext(); ) {
            Mark m = it.next();
            if (m.until < t || !m.target.isValid() || m.target.isDead()) { it.remove(); continue; }
            if (t % 5 == 0) {
                Location c = m.target.getLocation().add(0, m.target.getHeight() + 0.25, 0);
                double base = t * 0.25;
                for (int i = 0; i < m.stacks; i++) {
                    double a = base + Math.PI * 2 * i / m.stacks;
                    MFx.dust(c.clone().add(Math.cos(a) * 0.55, 0, Math.sin(a) * 0.55), 0xFFD25A, 0.9f, 1, 0);
                }
            }
        }
        for (Iterator<Mark> it = VENOM.values().iterator(); it.hasNext(); ) {
            Mark m = it.next();
            if (m.until < t || !m.target.isValid() || m.target.isDead()) { it.remove(); continue; }
            if (t % 20 == 0) {
                Player caster = Bukkit.getPlayer(m.caster);
                if (caster != null) m.cast.hitType(m.target, m.stacks * Serpentcoil.pw(), DamageType.WITHER);
                MFx.dust(MFx.center(m.target), 0x3B8A2E, 1.1f, m.stacks + 1, 0.3);
            }
        }
        for (Iterator<Hold> it = HOLDS.values().iterator(); it.hasNext(); ) {
            Hold h = it.next();
            if (h.until < t || !h.target.isValid() || h.target.isDead()) {
                it.remove();
                // a dead player keeps his Player object on respawn, so release him too (dead mobs need nothing)
                if (!h.target.isDead() || h.target instanceof Player) release(h);
                continue;
            }
            Vector v = h.target.getVelocity();
            h.target.setVelocity(new Vector(0, Math.min(0, v.getY()), 0));
            if (h.noAi && t % 4 == 0) h.target.getWorld().spawnParticle(Particle.ENCHANT, MFx.center(h.target), 3, 0.3, 0.4, 0.3, 0.2);
        }
    }

    /**
     * Releases one hold right away: before a frozen mob's chunk is saved (else setAware(false) is stored in the mob for
     * good) and when a held player dies.
     */
    static void unload(java.util.UUID id) {
        Hold h = HOLDS.remove(id);
        if (h != null) release(h);
    }

    /** A duel knockout is not a death: its marks must not follow either fighter home. */
    static void clear(UUID id) {
        unload(id);
        CONDEMN.remove(id);
        VENOM.remove(id);
    }

    /** Releases everything (plugin disable). */
    static void clear() {
        for (Hold h : HOLDS.values()) release(h);
        HOLDS.clear();
        CONDEMN.clear();
        VENOM.clear();
    }
}
