package dk.ondskabensherre.eventyr.content;

/**
 * One entry of content/advancements.json. The datapack key is eventyr:&lt;tab&gt;/&lt;id&gt;.
 * Criterion kinds: obtain:&lt;item&gt;, tier:&lt;n&gt;, kill_boss:&lt;boss&gt;, kill_mob:&lt;mob&gt;, structure:&lt;id&gt;,
 * quest:&lt;id&gt;, set:&lt;id&gt;, discover:&lt;id&gt;, stat:&lt;name&gt;:&lt;n&gt;, event:&lt;name&gt;.
 */
public final class AdvancementDef {
    public String id;
    public String parent;
    public String tab;
    public String title;
    public String description;
    public String icon;
    public String frame;
    public boolean hidden;
    public String criterion;

    public String key() {
        return tab + "/" + id;
    }
}
