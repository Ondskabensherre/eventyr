package dk.ondskabensherre.eventyr.legend;

import dk.ondskabensherre.eventyr.Keys;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Crowd control for the legendaries: {@link #hold} locks an entity (mobs lose AI, players lose walking and jumping),
 * {@link #root} only stops walking and jumping. Mobs carry a PDC marker while their AI is off, so a mob unloaded while
 * held gets its AI back when it loads again ({@link LegendModule} listens for that).
 */
final class LHold {
    private LHold() {}

    static final NamespacedKey MARK = Keys.key("legend_held");
    private static final NamespacedKey HOLD_MOD = Keys.key("legend_hold");
    private static final NamespacedKey ROOT_MOD = Keys.key("legend_root");

    private static final Map<UUID, Long> HOLD_UNTIL = new HashMap<>();
    private static final Map<UUID, Long> ROOT_UNTIL = new HashMap<>();
    private static final Map<UUID, LivingEntity> TRACKED = new HashMap<>();
    private static boolean ticking;

    /** Locks {@code e} for {@code ticks} (extends an existing hold). */
    static void hold(LivingEntity e, int ticks) {
        UUID id = e.getUniqueId();
        if (!HOLD_UNTIL.containsKey(id)) {
            if (e instanceof Player p) {
                mod(p, Attribute.MOVEMENT_SPEED, HOLD_MOD, true);
                mod(p, Attribute.JUMP_STRENGTH, HOLD_MOD, true);
                if (p.isFlying()) p.setFlying(false);
            } else if (e.hasAI()) {
                e.getPersistentDataContainer().set(MARK, PersistentDataType.BYTE, (byte) 1);
                e.setAI(false);
                if (e instanceof Mob m) m.setTarget(null);
            }
        }
        e.setVelocity(new Vector(0, Math.min(0, e.getVelocity().getY()), 0));
        HOLD_UNTIL.merge(id, LFx.now() + Math.max(1, ticks), Math::max);
        TRACKED.put(id, e);
        start();
    }

    /** Stops walking and jumping for {@code ticks}; the entity can still turn and attack. */
    static void root(LivingEntity e, int ticks) {
        UUID id = e.getUniqueId();
        if (!ROOT_UNTIL.containsKey(id)) {
            mod(e, Attribute.MOVEMENT_SPEED, ROOT_MOD, true);
            mod(e, Attribute.JUMP_STRENGTH, ROOT_MOD, true);
        }
        LFx.effect(e, PotionEffectType.SLOWNESS, ticks, 3);
        ROOT_UNTIL.merge(id, LFx.now() + Math.max(1, ticks), Math::max);
        TRACKED.put(id, e);
        start();
    }

    /** Bosses are only rooted (never lose their AI); everything else is held. */
    static void pin(LivingEntity e, int ticks) {
        if (LFx.isBoss(e)) root(e, Math.max(1, ticks / 2));
        else hold(e, ticks);
    }

    static boolean held(Entity e) {
        return HOLD_UNTIL.containsKey(e.getUniqueId());
    }

    static void release(LivingEntity e) {
        UUID id = e.getUniqueId();
        if (HOLD_UNTIL.remove(id) != null) unhold(e);
        if (ROOT_UNTIL.remove(id) != null) unroot(e);
        TRACKED.remove(id);
    }

    private static void unhold(LivingEntity e) {
        if (e instanceof Player p) {
            mod(p, Attribute.MOVEMENT_SPEED, HOLD_MOD, false);
            mod(p, Attribute.JUMP_STRENGTH, HOLD_MOD, false);
        } else if (e.getPersistentDataContainer().has(MARK, PersistentDataType.BYTE)) {
            e.getPersistentDataContainer().remove(MARK);
            e.setAI(true);
        }
    }

    private static void unroot(LivingEntity e) {
        mod(e, Attribute.MOVEMENT_SPEED, ROOT_MOD, false);
        mod(e, Attribute.JUMP_STRENGTH, ROOT_MOD, false);
    }

    private static void mod(LivingEntity e, Attribute a, NamespacedKey key, boolean add) {
        AttributeInstance inst = e.getAttribute(a);
        if (inst == null) return;
        inst.removeModifier(key);
        if (add) inst.addTransientModifier(new AttributeModifier(key, -1.0, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
    }

    private static void start() {
        if (ticking) return;
        ticking = true;
        LFx.loop(1, 1, i -> {
            long now = LFx.now();
            for (UUID id : new ArrayList<>(TRACKED.keySet())) {
                LivingEntity e = TRACKED.get(id);
                boolean gone = e == null || !e.isValid();
                Long h = HOLD_UNTIL.get(id);
                if (h != null && (gone || h <= now)) {
                    HOLD_UNTIL.remove(id);
                    if (e != null) unhold(e);   // also when dead: Paper reuses the Player on respawn, modifiers would stay
                } else if (h != null && e instanceof Player p) {
                    Vector v = p.getVelocity();
                    if (v.getX() * v.getX() + v.getZ() * v.getZ() > 1e-3) p.setVelocity(new Vector(0, Math.min(0, v.getY()), 0));
                }
                Long r = ROOT_UNTIL.get(id);
                if (r != null && (gone || r <= now)) {
                    ROOT_UNTIL.remove(id);
                    if (e != null) unroot(e);
                }
                if (!HOLD_UNTIL.containsKey(id) && !ROOT_UNTIL.containsKey(id)) TRACKED.remove(id);
            }
            return !TRACKED.isEmpty();
        }, () -> ticking = false);
    }

    static void shutdown() {
        for (LivingEntity e : new ArrayList<>(TRACKED.values())) if (e != null) release(e);
        TRACKED.clear();
        HOLD_UNTIL.clear();
        ROOT_UNTIL.clear();
        ticking = false;
    }
}
