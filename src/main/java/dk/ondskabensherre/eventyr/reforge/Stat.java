package dk.ondskabensherre.eventyr.reforge;

import java.util.Locale;

/**
 * One bonus a reforge prefix or a socketed gem can give. Percent stats are stored as fractions (0.07 = 7%).
 * Most become attribute modifiers on the item ({@link Upgrades#decorate}); the rest are read by {@link Combat}.
 */
enum Stat {
    /** Melee: % of the weapon's damage as attack damage. Ranged: projectile damage. Magic: ability damage. */
    DAMAGE("damage", true),
    /** Chance for a hit to deal +50% damage (melee and projectiles). */
    CRIT("crit chance", true),
    /** Melee: % of the weapon's attack speed. */
    ATTACK_SPEED("attack speed", true),
    /** Ability damage dealt while holding the item. */
    ABILITY("ability damage", true),
    /** Heals a share of the damage dealt (capped per second). */
    LIFESTEAL("life steal", true),
    /** Extra damage to bosses, world bosses and elites. */
    SLAYER("damage to bosses and elites", true),
    /** Chance to set the target on fire. */
    IGNITE("chance to set foes on fire", true),
    LUCK("luck", false),
    /** Flat max health in health points (2 = one heart). */
    MAX_HEALTH("max health", false),
    TOUGHNESS("armor toughness", false),
    /** % of this armor piece's own armor value. */
    ARMOR("armor", true),
    MOVE_SPEED("speed", true),
    KNOCKBACK_RES("knockback resistance", true),
    /** More healing received from every source (worn armor, capped). */
    HEALING("healing received", true),
    /** Less fire and lava damage taken (worn armor, capped). */
    FIRE_GUARD("fire damage taken", true),
    MINING_SPEED("mining speed", true);

    final String label;
    final boolean pct;

    Stat(String label, boolean pct) {
        this.label = label;
        this.pct = pct;
    }

    /** "+7% damage", "+1 luck", "-12% fire damage taken". */
    String text(double v) {
        String sign = this == FIRE_GUARD ? "-" : "+";
        return sign + num(pct ? v * 100 : v) + (pct ? "% " : " ") + label;
    }

    static String num(double v) {
        double r = Math.round(v * 100) / 100.0;
        return r == Math.floor(r) ? String.valueOf((long) r) : String.format(Locale.ROOT, "%s", r);
    }
}
