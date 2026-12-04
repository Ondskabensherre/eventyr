package dk.gabby.eventyr.ability.sig;

import dk.gabby.eventyr.ability.AbilityModule;

/**
 * Signature abilities, part one (abyssal_gaze … lunar_script, plus the Heliarch). The handlers live in the One*
 * classes grouped by theme; this class wires them into the ability module.
 */
public final class SigPartOne {
    private SigPartOne() {}

    public static void register(AbilityModule m) {
        OneFx.init();
        OneMelee.register(m);
        OneThrown.register(m);
        OneHeliarch.register(m);
        OneTotems.register(m);
        OneArcane.register(m);
        OneWards.register(m);
        OneEarth.register(m);
        OneSummon.register(m);
    }
}
