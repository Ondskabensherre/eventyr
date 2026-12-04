package dk.ondskabensherre.eventyr.mob;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.AbilityRef;

/**
 * One ability of a mob (mobs.json) or a boss phase (bosses.json): {"id","cooldown","chance","range","params"}
 * plus "telegraph_ticks" for bosses. Field names match the JSON.
 */
public final class MobAbility {

    public String id;
    public int cooldown;
    public double chance = 1.0;
    public double range = 16;
    public int telegraph_ticks;
    public JsonObject params;

    private transient AbilityRef ref;

    /** The ability as an {@link AbilityRef} (trigger "mob"), cached. */
    public AbilityRef ref() {
        if (ref == null) ref = ref(1.0);
        return ref;
    }

    /** A fresh ref with the cooldown scaled by {@code cooldownMult} (enraged / ascended bosses cast more often). */
    public AbilityRef ref(double cooldownMult) {
        AbilityRef r = new AbilityRef();
        r.id = id;
        r.trigger = "mob";
        r.cooldown = (int) Math.round(cooldown * cooldownMult);
        r.params = params == null ? new JsonObject() : params;
        return r;
    }

    public double num(String key, double fallback) {
        JsonElement e = params == null ? null : params.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
    }

    public boolean has(String key) {
        return params != null && params.has(key);
    }
}
