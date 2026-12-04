package dk.ondskabensherre.eventyr.command;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Keys;
import dk.ondskabensherre.eventyr.ability.AbilityModule;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.content.SignatureDef;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

/**
 * Shared pieces of /eventyr selftest and /eventyr stress: an {@link AbilityRef} for every registered library ability
 * and signature (params from the first content entry that uses it), dummy zombies, and a log tap that catches
 * exceptions abilities log (AbilityModule swallows them) or that their scheduled tasks throw.
 */
final class TestAbilities {
    private TestAbilities() {}

    /** Entity PDC on every test caster and target: drops are cleared and cleanup never misses them. */
    static final NamespacedKey DUMMY = Keys.key("test_dummy");

    /** One ability under test. */
    record Case(String id, AbilityRef ref) {}

    /** Every registered library ability, then every registered signature. */
    static List<Case> cases() {
        Content c = Eventyr.get().content();
        AbilityModule am = AbilityModule.get();
        Map<String, AbilityRef> lib = new LinkedHashMap<>();
        for (ItemDef d : c.items.values()) for (AbilityRef a : d.abilities) if (!a.isSignature()) lib.putIfAbsent(a.id, a);
        for (SetDef s : c.sets.values()) for (AbilityRef a : s.bonus.abilities) if (!a.isSignature()) lib.putIfAbsent(a.id, a);
        for (String file : new String[]{"mobs", "bosses"}) {
            JsonElement raw = c.raw(file);
            if (raw == null || !raw.isJsonArray()) continue;
            for (JsonElement e : raw.getAsJsonArray()) collectMob(e.getAsJsonObject(), lib);
        }
        List<Case> out = new ArrayList<>();
        if (am == null) return out;
        for (String id : new TreeSet<>(am.registeredLibrary())) {
            AbilityRef known = lib.get(id);
            AbilityRef r = new AbilityRef();
            r.id = id;
            r.trigger = known == null || known.trigger == null ? "right_click" : known.trigger;
            r.cooldown = 0;
            r.params = known == null || known.params == null ? new JsonObject() : known.params;
            out.add(new Case(id, r));
        }
        for (String id : new TreeSet<>(am.registeredSignatures())) {
            SignatureDef s = c.signatures.get(id);
            AbilityRef r = new AbilityRef();
            r.id = "sig:" + id;
            r.trigger = s == null || s.trigger == null ? "right_click" : s.trigger;
            r.cooldown = 0;
            r.params = new JsonObject();
            out.add(new Case("sig:" + id, r));
        }
        return out;
    }

    private static void collectMob(JsonObject mob, Map<String, AbilityRef> into) {
        List<JsonElement> lists = new ArrayList<>();
        if (mob.has("abilities")) lists.add(mob.get("abilities"));
        if (mob.has("phases") && mob.get("phases").isJsonArray()) {
            for (JsonElement ph : mob.getAsJsonArray("phases")) {
                if (ph.isJsonObject() && ph.getAsJsonObject().has("abilities")) lists.add(ph.getAsJsonObject().get("abilities"));
            }
        }
        for (JsonElement list : lists) {
            if (!list.isJsonArray()) continue;
            for (JsonElement a : list.getAsJsonArray()) {
                if (!a.isJsonObject() || !a.getAsJsonObject().has("id")) continue;
                JsonObject o = a.getAsJsonObject();
                AbilityRef r = new AbilityRef();
                r.id = o.get("id").getAsString();
                r.trigger = "mob";
                r.params = o.has("params") && o.get("params").isJsonObject() ? o.getAsJsonObject("params") : new JsonObject();
                into.putIfAbsent(r.id, r);
            }
        }
    }

    /** Library abilities and signatures used in content that have no handler. */
    static List<String> missing() {
        Content c = Eventyr.get().content();
        AbilityModule am = AbilityModule.get();
        TreeSet<String> out = new TreeSet<>();
        Map<String, AbilityRef> lib = new LinkedHashMap<>();
        for (ItemDef d : c.items.values()) for (AbilityRef a : d.abilities) if (!a.isSignature()) lib.putIfAbsent(a.id, a);
        for (SetDef s : c.sets.values()) for (AbilityRef a : s.bonus.abilities) if (!a.isSignature()) lib.putIfAbsent(a.id, a);
        for (String file : new String[]{"mobs", "bosses"}) {
            JsonElement raw = c.raw(file);
            if (raw == null || !raw.isJsonArray()) continue;
            for (JsonElement e : raw.getAsJsonArray()) collectMob(e.getAsJsonObject(), lib);
        }
        for (String id : lib.keySet()) if (am == null || !am.registeredLibrary().contains(id)) out.add(id);
        for (String id : c.signatures.keySet()) if (am == null || !am.registeredSignatures().contains(id)) out.add("sig:" + id);
        return new ArrayList<>(out);
    }

    /** A still zombie (AI off, no burning, no drops) used as caster or target. */
    static Zombie dummy(Location at, double health) {
        return at.getWorld().spawn(at, Zombie.class, z -> {
            z.setAI(false);
            z.setShouldBurnInDay(false);
            z.setPersistent(false);
            z.setRemoveWhenFarAway(false);
            z.setSilent(true);
            z.setCanPickupItems(false);
            if (z.getEquipment() != null) z.getEquipment().clear();
            AttributeInstance hp = z.getAttribute(Attribute.MAX_HEALTH);
            if (hp != null) {
                hp.setBaseValue(Math.min(1024, health));
                z.setHealth(Math.min(1024, health));
            }
            z.getPersistentDataContainer().set(DUMMY, PersistentDataType.BYTE, (byte) 1);
        });
    }

    static boolean isDummy(Entity e) {
        return e.getPersistentDataContainer().has(DUMMY);
    }

    /** Entities a test may have left behind: anything but players and test dummies. */
    static boolean foreign(Entity e) {
        return !(e instanceof Player) && !isDummy(e);
    }

    /** Collects logged exceptions on the plugin logger while installed; tagged with whatever test case is current. */
    static final class LogTap extends Handler {
        final List<String> caught = new ArrayList<>();
        private final Logger logger = Eventyr.get().getLogger();
        String current = "?";

        LogTap install() {
            logger.addHandler(this);
            return this;
        }

        void uninstall() {
            logger.removeHandler(this);
        }

        @Override
        public void publish(LogRecord r) {
            if (r.getThrown() == null) return;
            Throwable t = r.getThrown();
            StackTraceElement at = t.getStackTrace().length > 0 ? t.getStackTrace()[0] : null;
            caught.add(current + " | " + t + (at == null ? "" : " at " + at));
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }
}
