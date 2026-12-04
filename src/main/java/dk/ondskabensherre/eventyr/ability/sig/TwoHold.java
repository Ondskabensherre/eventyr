package dk.ondskabensherre.eventyr.ability.sig;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Crowd control for part two: {@link #hold} locks an entity completely (mobs lose AI, players lose movement and
 * jumping), {@link #root} only stops walking and jumping, {@link #silence} puts every Eventyr ability of the victim
 * on cooldown. Mobs carry a PDC marker while their AI is off so a mob unloaded while held gets its AI back on load.
 */
final class TwoHold implements Listener {

    private static final NamespacedKey MARK = Keys.key("sig2_held");
    private static final NamespacedKey HOLD_MOD = Keys.key("sig2_hold");
    private static final NamespacedKey ROOT_MOD = Keys.key("sig2_root");

    private static final Map<UUID, Long> HOLD_UNTIL = new HashMap<>();
    private static final Map<UUID, Long> ROOT_UNTIL = new HashMap<>();
    private static final Map<UUID, LivingEntity> TRACKED = new HashMap<>();
    private static boolean ticking;

    /** Locks {@code e} completely for {@code ticks} (extends an existing hold). */
    static void hold(LivingEntity e, int ticks) {
        UUID id = e.getUniqueId();
        long end = TwoFx.now() + Math.max(1, ticks);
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
        HOLD_UNTIL.merge(id, end, Math::max);
        TRACKED.put(id, e);
        start();
    }

    /** Stops walking and jumping (Slowness IV look) for {@code ticks}; the entity can still turn and attack. */
    static void root(LivingEntity e, int ticks) {
        UUID id = e.getUniqueId();
        if (!ROOT_UNTIL.containsKey(id)) {
            mod(e, Attribute.MOVEMENT_SPEED, ROOT_MOD, true);
            mod(e, Attribute.JUMP_STRENGTH, ROOT_MOD, true);
        }
        TwoFx.effect(e, PotionEffectType.SLOWNESS, ticks, 3);
        ROOT_UNTIL.merge(id, TwoFx.now() + Math.max(1, ticks), Math::max);
        TRACKED.put(id, e);
        start();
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
        TwoFx.loop(1, 1, i -> {
            long now = TwoFx.now();
            for (UUID id : new ArrayList<>(TRACKED.keySet())) {
                LivingEntity e = TRACKED.get(id);
                boolean gone = e == null || !e.isValid();
                Long h = HOLD_UNTIL.get(id);
                if (h != null && (gone || h <= now)) {
                    HOLD_UNTIL.remove(id);
                    if (!gone) unhold(e);
                } else if (h != null && e instanceof Player p) {
                    Vector v = p.getVelocity();
                    if (v.getX() * v.getX() + v.getZ() * v.getZ() > 1e-3) p.setVelocity(new Vector(0, Math.min(0, v.getY()), 0));
                }
                Long r = ROOT_UNTIL.get(id);
                if (r != null && (gone || r <= now)) {
                    ROOT_UNTIL.remove(id);
                    if (!gone) unroot(e);
                }
                if (!HOLD_UNTIL.containsKey(id) && !ROOT_UNTIL.containsKey(id)) TRACKED.remove(id);
            }
            return !TRACKED.isEmpty();
        }, () -> ticking = false);
    }

    static void shutdown() {
        for (LivingEntity e : new ArrayList<>(TRACKED.values())) if (e != null && e.isValid()) release(e);
        TRACKED.clear();
        HOLD_UNTIL.clear();
        ROOT_UNTIL.clear();
    }

    // ------------------------------------------------------------------ silence

    /**
     * Silences {@code e} for {@code ticks}: every Eventyr ability it could fire is put on (at least) that cooldown.
     * Players: all abilities of the Eventyr items they carry. Mobs: the abilities listed for their Eventyr mob id.
     */
    static void silence(LivingEntity e, int ticks) {
        AbilityModule m = AbilityModule.get();
        if (m == null || ticks <= 0) return;
        if (e instanceof Player p) {
            Set<String> keys = new HashSet<>();
            for (ItemStack s : p.getInventory().getContents()) {
                ItemDef d = ItemModule.defOf(s);
                if (d == null) continue;
                for (AbilityRef a : d.abilities) keys.add(d.id + ":" + a.id);
            }
            for (String k : keys) if (m.cooldownLeft(p, k) < ticks) m.setCooldown(p, k, ticks);
            p.sendActionBar(Component.text("Silenced!", TextColor.color(0x9A8AB0)));
            return;
        }
        String id = e.getPersistentDataContainer().get(Keys.MOB_ID, PersistentDataType.STRING);
        if (id == null) return;
        Set<String> abilities = new HashSet<>();
        for (String file : new String[]{"mobs", "bosses"}) {
            JsonElement raw = Eventyr.get().content().raw(file);
            if (raw == null || !raw.isJsonArray()) continue;
            for (JsonElement el : raw.getAsJsonArray()) {
                if (el.isJsonObject() && el.getAsJsonObject().has("id") && id.equals(el.getAsJsonObject().get("id").getAsString())) {
                    collect(el, abilities);
                }
            }
        }
        for (String a : abilities) {
            String k = "_:" + a;
            if (m.cooldownLeft(e, k) < ticks) m.setCooldown(e, k, ticks);
        }
    }

    /** Collects every ability id found in "abilities" arrays anywhere inside a mob/boss definition. */
    private static void collect(JsonElement el, Set<String> out) {
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            for (var en : o.entrySet()) {
                if (en.getKey().equals("abilities") && en.getValue().isJsonArray()) {
                    for (JsonElement a : en.getValue().getAsJsonArray()) {
                        if (a.isJsonObject() && a.getAsJsonObject().has("id")) out.add(a.getAsJsonObject().get("id").getAsString());
                    }
                } else collect(en.getValue(), out);
            }
        } else if (el.isJsonArray()) {
            JsonArray arr = el.getAsJsonArray();
            for (JsonElement a : arr) collect(a, out);
        }
    }

    // ------------------------------------------------------------------ listeners

    @EventHandler
    public void onLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            if (en instanceof LivingEntity le && !HOLD_UNTIL.containsKey(le.getUniqueId())
                    && le.getPersistentDataContainer().has(MARK, PersistentDataType.BYTE)) {
                le.getPersistentDataContainer().remove(MARK);
                le.setAI(true);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        release(e.getPlayer());
    }
}
