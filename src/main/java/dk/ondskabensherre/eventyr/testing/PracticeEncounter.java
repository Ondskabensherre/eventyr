package dk.ondskabensherre.eventyr.testing;

import java.util.function.BooleanSupplier;

/** The owning combat module retains damage routing and all cleanup responsibilities. */
public record PracticeEncounter(BooleanSupplier running, Runnable cancel) {
    public boolean active() { return running.getAsBoolean(); }
    public void stop() { cancel.run(); }
}
