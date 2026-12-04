package dk.ondskabensherre.eventyr.ability;

/**
 * Implementation of one library ability (e.g. "fireball") or one signature (e.g. "final_verdict").
 * Register with {@link AbilityModule#register(String, AbilityHandler)} / {@link AbilityModule#registerSignature}.
 */
@FunctionalInterface
public interface AbilityHandler {

    /**
     * Runs the ability. Return false if it could not be used right now (no target, wrong conditions, not charged);
     * the cooldown is then not started. Returning true starts the cooldown.
     */
    boolean run(AbilityContext ctx);
}
