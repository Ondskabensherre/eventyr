package dk.ondskabensherre.eventyr.enchant;

import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.scheduler.BukkitTask;

import java.util.HashSet;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.logging.Level;

/**
 * One timer for every delayed enchantment effect (echo hits, lightning, display lifetimes) plus the entities those
 * effects spawned, so {@link #stop()} cancels all pending work and removes every spawned entity at once.
 */
final class Later {

    private record Job(long due, long seq, Runnable run) {}

    private final PriorityQueue<Job> queue = new PriorityQueue<>((a, b) -> a.due != b.due ? Long.compare(a.due, b.due)
            : Long.compare(a.seq, b.seq));
    private final Set<Entity> owned = new HashSet<>();
    private BukkitTask task;
    private long seq;

    void start() {
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.enchant.Later").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
    }

    void stop() {
        if (task != null) task.cancel();
        task = null;
        queue.clear();
        for (Entity e : owned) if (e.isValid()) e.remove();
        owned.clear();
    }

    /** Runs {@code r} on the main thread after {@code ticks} ticks. */
    void after(int ticks, Runnable r) {
        queue.add(new Job(Bukkit.getCurrentTick() + Math.max(1, ticks), seq++, r));
    }

    /** Tracks a spawned entity and removes it after {@code ticks} (or on stop). */
    void own(Entity e, int ticks) {
        owned.add(e);
        after(ticks, () -> {
            owned.remove(e);
            if (e.isValid()) e.remove();
        });
    }

    private void tick() {
        long now = Bukkit.getCurrentTick();
        while (!queue.isEmpty() && queue.peek().due <= now) {
            Job j = queue.poll();
            try {
                j.run.run();
            } catch (Throwable t) {
                Eventyr.get().getLogger().log(Level.WARNING, "Enchantment effect threw", t);
            }
        }
    }
}
