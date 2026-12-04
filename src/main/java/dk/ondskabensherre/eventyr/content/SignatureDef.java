package dk.ondskabensherre.eventyr.content;

import com.google.gson.JsonObject;

/** One entry of content/signatures.json: a unique ability owned by exactly one item. */
public final class SignatureDef {
    public String id;
    public String item;
    public String name;
    public String trigger;
    public int cooldown;
    public String description;
    public String mechanic;
    public JsonObject params = new JsonObject();
}
