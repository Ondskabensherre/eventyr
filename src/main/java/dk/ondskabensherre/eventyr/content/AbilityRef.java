package dk.ondskabensherre.eventyr.content;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * An ability attached to an item, set bonus, mob or boss phase: {"id","trigger","cooldown","params"}.
 * Signature abilities use id "sig:<signature id>" and take their params from signatures.json.
 */
public final class AbilityRef {

    public String id;
    public String trigger;
    public int cooldown;
    public JsonObject params;

    public boolean isSignature() {
        return id != null && id.startsWith("sig:");
    }

    public String signatureId() {
        return isSignature() ? id.substring(4) : null;
    }

    public double num(String key, double fallback) {
        JsonElement e = params == null ? null : params.get(key);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : fallback;
    }

    public String str(String key, String fallback) {
        JsonElement e = params == null ? null : params.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    public boolean bool(String key, boolean fallback) {
        JsonElement e = params == null ? null : params.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsBoolean() : fallback;
    }

    /** Copy carrying the given params (used to hand signature params to a signature handler). */
    public AbilityRef withParams(JsonObject p) {
        AbilityRef r = new AbilityRef();
        r.id = id; r.trigger = trigger; r.cooldown = cooldown; r.params = p;
        return r;
    }
}
