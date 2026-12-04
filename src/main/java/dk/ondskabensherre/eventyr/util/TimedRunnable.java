package dk.ondskabensherre.eventyr.util;

import dk.ondskabensherre.eventyr.Perf;
import org.bukkit.scheduler.BukkitRunnable;

/** Keeps BukkitRunnable's own task ID and cancel semantics while timing its callback. */
public abstract class TimedRunnable extends BukkitRunnable {
    private final Perf.Counter counter;
    protected TimedRunnable(String source) { counter = Perf.counter(Perf.taskName(source)); }
    @Override public final void run() {
        long start = System.nanoTime();
        try { runTimed(); } finally { counter.add(System.nanoTime() - start); }
    }
    protected abstract void runTimed();
}
