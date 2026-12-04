package dk.ondskabensherre.eventyr.mob;

import java.util.concurrent.ThreadLocalRandom;

/** A drop entry of a mob or boss: {"item","chance","min","max"}. */
public final class Drop {

    public String item;
    public double chance = 1.0;
    public int min = 1;
    public int max = 1;

    /** Rolled stack size between min and max (inclusive). */
    public int amount() {
        int lo = Math.max(1, min), hi = Math.max(lo, max);
        return lo + ThreadLocalRandom.current().nextInt(hi - lo + 1);
    }

    /** Eventyr id of the dropped item, or null for vanilla items. */
    public String eventyrId() {
        return item != null && item.startsWith("eventyr:") ? item.substring(8) : null;
    }
}
