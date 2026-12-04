package dk.ondskabensherre.eventyr.content;

/** One entry of content/materials.json. {@code base} is the vanilla item it is built on (stackable). */
public final class MaterialDef {
    public String id;
    public String name;
    public int tier;
    public String rarity;
    public String description;
    public String source;
    public String base;
}
