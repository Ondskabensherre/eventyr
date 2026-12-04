package dk.ondskabensherre.eventyr.loot;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.content.ItemDef;

/** Crafting owns Deepsteel and later utility tools. RNG gear keeps weapons, armor and early tools. */
public final class LootPolicy {
    private LootPolicy() {}

    public static boolean lateTool(ItemDef item) {
        return item != null && item.isTool() && item.tier >= 4;
    }

    public static boolean allows(String ref) {
        if (ref == null) return false;
        if (!ref.startsWith("eventyr:")) return true;
        return !lateTool(Eventyr.get().content().items.get(ref.substring(8)));
    }

    /** Source-specific finds keep their published odds rather than leaking into every rarity-based pool. */
    public static boolean dedicated(ItemDef item) {
        return item.rng_only;
    }

    public static boolean dedicatedMaterial(String id) {
        return id != null && (id.endsWith("_zircon") || id.endsWith("_aquamarine"));
    }
}
