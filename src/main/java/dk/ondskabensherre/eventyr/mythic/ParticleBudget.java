package dk.ondskabensherre.eventyr.mythic;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** One allowance across a polished weapon's overlapping casts and all their child timelines. */
final class ParticleBudget {
    private static final int LIMIT = 150;
    private final Map<UUID, Frame> frames = new HashMap<>();
    private record Frame(long tick, int used) {}

    int take(UUID owner, long tick, int requested) {
        if (requested <= 0) return 0;
        Frame previous = frames.get(owner);
        int used = previous == null || previous.tick != tick ? 0 : previous.used;
        int allowed = Math.min(requested, LIMIT-used);
        frames.put(owner,new Frame(tick,used+allowed));
        return allowed;
    }

    void remove(UUID owner) { frames.remove(owner); }
    void clear() { frames.clear(); }
}
