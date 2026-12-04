package dk.ondskabensherre.eventyr.mythic;

import dk.ondskabensherre.eventyr.ability.AbilityContext;
import dk.ondskabensherre.eventyr.content.AbilityRef;
import dk.ondskabensherre.eventyr.content.ItemDef;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;

/**
 * Everything one mythic adds on top of its item abilities. Every hook is only called while the player holds that
 * mythic (a real, current copy) in the main hand.
 */
interface Moveset {

    /** Melee cadence/arc input versus caster cadence. Every mythic applies damage through its scripted casts. */
    boolean melee();

    /** HUD colour of the meter. */
    int color();

    /** One character shown before the weapon name on the HUD. */
    String glyph();

    /**
     * One combo step (1, 2 or 3 = finisher). {@code direct} is the entity the left-click struck (null for a swing at
     * the air) and {@code hit} the cancelled vanilla melee event (melee mythics only, else null).
     */
    void combo(Player p, PState s, ItemDef def, int step, LivingEntity direct, EntityDamageByEntityEvent hit);

    /** The F move when the item itself has no swap_hand ability. */
    default void skill3(Player p, PState s, ItemDef def) {}

    /** Sneak + Right-click when the item has no ability for it (Heliarch's Target Designator). */
    default void sneakUse(Player p, PState s) {}

    /** Sneak + F with a full meter. Return true if the ultimate started (the meter is then emptied). */
    boolean ultimate(Player p, PState s, ItemDef def);

    /** Every tick while held. */
    default void held(Player p, PState s, long now) {}

    /** The player stopped holding it (switched, dropped, quit, died). Remove held-only visuals. */
    default void unheld(Player p, PState s) {}

    /** Damage the holder deals to {@code victim} (melee, projectiles and abilities); may modify or cancel. */
    default void dealt(Player p, PState s, LivingEntity victim, EntityDamageByEntityEvent e) {}

    /** Incoming damage, early (negation moves: parries, stances). */
    default void guard(Player p, PState s, EntityDamageEvent e) {}

    /** Incoming damage that would kill, last word (death saves). */
    default void lethal(Player p, PState s, EntityDamageEvent e) {}

    default void killed(Player p, PState s, LivingEntity dead) {}

    /** After one of the item's own abilities was used. */
    default void used(Player p, PState s, AbilityContext ctx) {}

    /** Before a right-click item ability fires: a modified copy to cast instead, or null to leave it alone. */
    default AbilityRef override(Player p, PState s, AbilityRef ref) {
        return null;
    }

    /** Extra HUD text after the meter, or null. */
    default String hud(Player p, PState s, long now) {
        return null;
    }
}
