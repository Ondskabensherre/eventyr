package dk.ondskabensherre.eventyr.gadget;

import java.util.Map;
import java.util.Set;

/**
 * Item and signature ids of the gadget package (content comes from tools/patches/40_gadgets_patch.py; keep both in
 * sync). Params are always read live from signatures.json.
 */
final class Kit {
    private Kit() {}

    /** Drill item id -> its bore signature. */
    static final Map<String, String> DRILLS = Map.of(
            "clatterbore", "rattle_bore",
            "deepbite_auger", "deepbite_bore",
            "cinderjaw_bore", "magma_bore",
            "starcore_excavator", "starcore_bore");

    /** Chainsaw item id -> its grind signature. */
    static final Map<String, String> SAWS = Map.of(
            "sputtering_chainsaw", "sputter_grind",
            "deepcut_chainsaw", "deepcut_grind",
            "tidegnaw_chainsaw", "tidegnaw_grind",
            "thousandtooth", "thousandtooth_grind");

    /** Every item that counts as a chainsaw (ours plus the foundry Chainsaw). */
    static final Set<String> CHAINSAWS = Set.of("sputtering_chainsaw", "deepcut_chainsaw", "chainsaw",
            "tidegnaw_chainsaw", "thousandtooth");

    /** The drill with the Starcore Lance (sneak + right-click). */
    static final String LANCE_DRILL = "starcore_excavator";
    /** The chainsaw with the rip dash (sneak + right-click). */
    static final String RIP_SAW = "thousandtooth";
}
