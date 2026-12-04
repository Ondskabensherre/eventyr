package dk.ondskabensherre.eventyr;

import org.bukkit.NamespacedKey;

/** Persistent-data keys shared between modules. */
public final class Keys {
    private Keys() {}

    public static final String NS = "eventyr";

    /** On items: the Eventyr item or material id. */
    public static final NamespacedKey ITEM_ID = key("id");
    /** On items: the content version the item was built with. */
    public static final NamespacedKey VERSION = key("ver");
    /** On mythic items: the serial number of the one real copy. */
    public static final NamespacedKey MYTHIC_SERIAL = key("mythic_serial");
    /** On projectiles: the item id of the weapon that fired them. */
    public static final NamespacedKey PROJECTILE_WEAPON = key("proj_weapon");
    /** On projectiles: damage override from the weapon's projectile_damage stat. */
    public static final NamespacedKey PROJECTILE_DAMAGE = key("proj_damage");
    /** On entities: the Eventyr mob or boss id. */
    public static final NamespacedKey MOB_ID = key("mob");

    public static NamespacedKey key(String path) {
        return new NamespacedKey(NS, path);
    }
}
