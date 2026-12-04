package dk.ondskabensherre.eventyr.mythic;

import org.bukkit.Location;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Per-player mythic state: ultimate meter, combo progress and the passives' counters. In memory only. */
final class PState {
    String ultimateFailure;

    final UUID id;

    // meter and HUD
    double meter;
    long lastCombat;
    long hudPause;
    long humTick;
    /** Mythic id held last tick (to notice switching away). */
    String held;

    // input and combo
    int step;
    long stepTick = -1000;
    long swingTick = -1000;
    long useTick = -1000;
    long lastAttack;

    /** Tick until which the current ultimate runs (meter does not fill meanwhile). */
    long ultUntil;
    /** Tick until which fall damage is ignored (after Supernova's launch). */
    long noFallUntil;

    // Starwarden's Verdict
    long parryUntil;

    // Tome of the Eclipse
    long fadeUntil;
    boolean fadeCrit;
    long blinkReady;

    // Skyfire Scepter
    double heat;
    long lastCast;
    long infernoUntil;
    long rideReady;
    /** Chain of the Hellgate: tick the Hellhook is ready again. */
    long hookReady;
    MeteorRide meteorRide;

    // Stillwatch Hourglass
    int stored;
    int storeClock;
    long borrowReady;
    long stillUntil;
    double stillRadius;
    Location stillCenter;
    final Map<UUID, Double> queued = new HashMap<>();

    // Whisperwind
    boolean sheathed;
    long stanceUntil;

    PState(UUID id) {
        this.id = id;
    }

    boolean ulting(long now) {
        return ultUntil > now;
    }
}
