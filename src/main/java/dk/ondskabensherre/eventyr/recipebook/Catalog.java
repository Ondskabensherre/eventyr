package dk.ondskabensherre.eventyr.recipebook;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.item.ItemModule;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;

/**
 * The browsable index, rebuilt whenever the content (or one of the optional content files) changes and otherwise
 * served from memory so the GUI opens instantly. Main thread only.
 */
final class Catalog {

    private static Catalog current;
    private static long lastCheck;

    static final Comparator<Entry> DEFAULT_ORDER = Comparator
            .comparingInt((Entry e) -> e.tier).thenComparingInt(e -> e.rarityRank)
            .thenComparing(e -> e.group).thenComparingInt(e -> e.slot).thenComparing(e -> e.name);

    final String stamp;
    final Content content;
    final Map<Entry.Cat, List<Entry>> byCat = new EnumMap<>(Entry.Cat.class);
    final List<Entry> browsable = new ArrayList<>();
    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private final Map<String, String> alias = new HashMap<>();
    private final List<Recipe> recipes = new ArrayList<>();
    /** Name colours by rarity id; fishing.json adds its own rarities. */
    final Map<String, Integer> rarityColors = new HashMap<>(Map.of("trash", 0x9A9A9A, "mythical", 0xFF4D6D, "exotic", 0x7DF9FF));

    static Catalog get() {
        Content c = Eventyr.get().content();
        long now = System.currentTimeMillis();
        if (current == null || current.content != c || now - lastCheck > 2000) {
            lastCheck = now;
            String stamp = c.version + "|" + Extras.stamp();
            if (current == null || !current.stamp.equals(stamp)) current = new Catalog(c, stamp);
        }
        return current;
    }

    static void clear() {
        current = null;
    }

    private Catalog(Content c, String stamp) {
        this.content = c;
        this.stamp = stamp;
        ItemModule.RARITY_COLORS.forEach((k, v) -> rarityColors.put(k, v.value()));
        run("items", () -> Items.add(this, c));
        run("extra content", () -> Extras.add(this, c));
        finish();
        run("sources", () -> Sources.derive(this, c));
    }

    private static void run(String what, Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            Eventyr.get().getLogger().log(Level.WARNING, "Recipe browser: could not index " + what, e);
        }
    }

    // ------------------------------------------------------------------ building

    Entry add(Entry e) {
        entries.put(e.ref, e);
        return e;
    }

    void alias(String from, String to) {
        alias.putIfAbsent(from, to);
    }

    void recipe(Recipe r) {
        if (r != null) recipes.add(r);
    }

    private void finish() {
        for (Recipe r : recipes) {
            r.canonicalize(this::canon);
            Entry result = entries.get(r.result);
            if (result == null) continue;
            result.recipes.add(r);
            for (String ref : r.refs()) {
                Entry ingredient = find(ref);
                if (ingredient == null) continue;
                link(ingredient, r);
                if (ingredient.kind == Entry.Kind.TAG) {
                    for (Material m : ingredient.members) {
                        Entry member = find(m.getKey().toString());
                        if (member != null) link(member, r);
                    }
                }
            }
        }
        for (Entry.Cat cat : Entry.Cat.values()) byCat.put(cat, new ArrayList<>());
        for (Entry e : entries.values()) {
            if (!e.browsable()) continue;
            browsable.add(e);
            byCat.get(e.cat).add(e);
        }
        byCat.values().forEach(l -> l.sort(DEFAULT_ORDER));
    }

    private static void link(Entry ingredient, Recipe r) {
        if (!ingredient.usedIn.contains(r)) ingredient.usedIn.add(r);
    }

    // ------------------------------------------------------------------ lookup

    int color(String rarity) {
        return rarityColors.getOrDefault(rarity == null ? "common" : rarity, 0xE8E8E8);
    }

    /** Canonical form of a reference: lower case, namespaced, aliases resolved. */
    String canon(String ref) {
        if (ref == null) return "";
        String r = ref.trim().toLowerCase(Locale.ROOT);
        if (r.startsWith("#")) return r.contains(":") ? r : "#minecraft:" + r.substring(1);
        if (!r.contains(":")) r = "minecraft:" + r;
        String a = alias.get(r);
        return a != null ? a : r;
    }

    /** The entry for a reference, creating vanilla item and tag entries on demand; null for unknown references. */
    Entry find(String ref) {
        String c = canon(ref);
        Entry e = entries.get(c);
        if (e != null) return e;
        if (c.startsWith("#")) return tagEntry(c);
        if (c.startsWith("minecraft:")) return vanillaEntry(c);
        return null;
    }

    private Entry vanillaEntry(String c) {
        Material m = Material.matchMaterial(c);
        if (m == null || !m.isItem() || m.isAir()) return null;
        Entry e = new Entry(c, Json.title(c), Entry.Kind.VANILLA);
        e.factory = () -> new ItemStack(m);
        entries.put(c, e);
        return e;
    }

    private Entry tagEntry(String c) {
        NamespacedKey key = NamespacedKey.fromString(c.substring(1));
        Tag<Material> tag = key == null ? null : Bukkit.getTag(Tag.REGISTRY_ITEMS, key, Material.class);
        if (tag == null) return null;
        List<Material> members = new ArrayList<>();
        for (Material m : tag.getValues()) if (m.isItem() && !m.isAir()) members.add(m);
        members.sort(Comparator.comparing(Material::name));
        if (members.isEmpty()) return null;
        Entry e = new Entry(c, "Any " + Json.title(c), Entry.Kind.TAG);
        e.members = members;
        e.factory = () -> new ItemStack(members.getFirst());
        entries.put(c, e);
        return e;
    }

    /** Eventyr and fishing references only: a plain name search for the command suggestions. */
    List<String> refs() {
        List<String> out = new ArrayList<>();
        for (Entry e : browsable) out.add(e.ref);
        return out;
    }
}
