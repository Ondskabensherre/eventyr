package dk.ondskabensherre.eventyr.reforge;

import dk.ondskabensherre.eventyr.content.ItemDef;

/** What kind of gear an item is for reforging and sockets; null from {@link #of} means "cannot be upgraded". */
enum Category {
    MELEE("weapon"), RANGED("ranged weapon"), MAGIC("magic weapon"), ARMOR("armor"), TOOL("tool");

    final String label;

    Category(String label) {
        this.label = label;
    }

    static Category of(ItemDef d) {
        if (d == null || d.type == null) return null;
        if (d.isMelee()) return MELEE;
        if (d.type.equals("bow") || d.type.equals("crossbow")) return RANGED;
        if (d.isRanged()) return MAGIC;                 // staff, wand, tome, throwing
        if (d.isArmor()) return ARMOR;
        if (d.isTool()) return TOOL;
        if (d.isMythic()) return MAGIC;
        return null;                                    // artifacts, accessories, gadgets, consumables, summons
    }

    boolean weapon() {
        return this == MELEE || this == RANGED || this == MAGIC;
    }
}
