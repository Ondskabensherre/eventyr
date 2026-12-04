package dk.ondskabensherre.eventyr;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

/** Host-owned, bounded scheduler accounting. Reflection is used only when scheduling, never on a tick. */
public final class Perf {
    private Perf() {}
    private static final Map<String, BukkitScheduler> SCHEDULERS = new ConcurrentHashMap<>();
    private static final Map<String, Counter> COUNTERS = new ConcurrentHashMap<>();
    private static final Map<String, String> OWNERS = new ConcurrentHashMap<>();
    private static volatile int sinceTick;

    public static final class Counter {
        private long calls, nanos, max;
        public synchronized void add(long elapsed) { calls++; nanos += elapsed; max = Math.max(max, elapsed); }
        private synchronized Row row(String name) { return new Row(name, calls, nanos, max); }
        private synchronized void reset() { calls = nanos = max = 0; }
    }
    private record Row(String name, long calls, long nanos, long max) {}

    /** Stable keys only: never pass player UUIDs, task IDs or receipt IDs. */
    public static Counter counter(String name) { return COUNTERS.computeIfAbsent(name, k -> new Counter()); }

    public static Runnable timed(String name, Runnable task) {
        Counter c = counter(name);
        return () -> {
            long start = System.nanoTime();
            try { task.run(); } finally { c.add(System.nanoTime() - start); }
        };
    }

    public static <T> Consumer<T> entity(String source, Consumer<T> task) {
        Counter c = counter("task/" + owner(source) + "/entity");
        return value -> {
            long start = System.nanoTime();
            try { task.accept(value); } finally { c.add(System.nanoTime() - start); }
        };
    }

    public static void modules(List<String> names) {
        OWNERS.clear();
        for (String name : names) OWNERS.put(name, name.substring(name.lastIndexOf('.') + 1));
    }

    private static String owner(String source) {
        String exact = OWNERS.get(source);
        if (exact != null) return exact;
        // Helpers scheduled by a package with several modules retain a distinct source-class row.
        String pkg = source.substring(0, source.lastIndexOf('.') + 1);
        String found = null;
        for (var e : OWNERS.entrySet()) if (e.getKey().startsWith(pkg)
                && e.getKey().lastIndexOf('.') == pkg.length() - 1) {
            if (found != null) return source.substring("dk.ondskabensherre.eventyr.".length());
            found = e.getValue();
        }
        return found != null ? found : source.substring("dk.ondskabensherre.eventyr.".length());
    }

    /** All callback overloads keep Bukkit's original task, cancellation, delay, period and thread. */
    public static BukkitScheduler scheduler(String source) {
        return SCHEDULERS.computeIfAbsent(source, key -> (BukkitScheduler) Proxy.newProxyInstance(
                BukkitScheduler.class.getClassLoader(), new Class<?>[]{BukkitScheduler.class}, (proxy, method, args) -> {
                    Object[] forwarded = args;
                    if (args != null && args.length > 1 && (method.getName().startsWith("runTask")
                            || method.getName().startsWith("schedule"))) {
                        forwarded = args.clone();
                        String name = "task/" + owner(key) + (method.getName().contains("Async") ? "/async" : "/main");
                        if (args[1] instanceof Runnable r && method.getParameterTypes()[1] == Runnable.class) {
                            forwarded[1] = timed(name, r);
                        } else if (args[1] instanceof Consumer<?> consumer) {
                            @SuppressWarnings("unchecked") Consumer<BukkitTask> task = (Consumer<BukkitTask>) consumer;
                            Counter c = counter(name);
                            forwarded[1] = (Consumer<BukkitTask>) t -> {
                                long start = System.nanoTime();
                                try { task.accept(t); } finally { c.add(System.nanoTime() - start); }
                            };
                        }
                    }
                    try { return method.invoke(Bukkit.getScheduler(), forwarded); }
                    catch (InvocationTargetException e) { throw e.getCause(); }
                }));
    }

    public static String taskName(String source) { return "task/" + owner(source) + "/main"; }

    public static void reset() {
        COUNTERS.values().forEach(Counter::reset);
        sinceTick = Bukkit.getCurrentTick();
    }

    public static int show(CommandSender sender, int page) {
        long ticks = Math.max(1L, Integer.toUnsignedLong(Bukkit.getCurrentTick() - sinceTick));
        List<Row> rows = new ArrayList<>();
        COUNTERS.forEach((name, c) -> { if (!name.startsWith("startup/")) rows.add(c.row(name)); });
        rows.sort(Comparator.comparingLong(Row::nanos).reversed().thenComparing(Row::name));
        int pages = Math.max(1, (rows.size() + 14) / 15);
        page = Math.min(page, pages);
        sender.sendMessage("Eventyr perf: " + ticks + " ticks, page " + page + "/" + pages
                + ". /eventyr perf reset starts a new sample.");
        sender.sendMessage("task main: ms/server tick | calls | mean ms/call | max ms/call (async and io are separate wall times)");
        for (Row r : rows.subList(Math.min((page - 1) * 15, rows.size()), Math.min(page * 15, rows.size()))) {
            String perTick = r.name.startsWith("task/") && r.name.endsWith("/main")
                    ? String.format(Locale.ROOT, "%.4f ms/tick", r.nanos / 1e6 / ticks) : "wall";
            sender.sendMessage(String.format(Locale.ROOT, "%s: %s | %d | %.4f | %.3f",
                    r.name, perTick, r.calls, r.calls == 0 ? 0 : r.nanos / 1e6 / r.calls, r.max / 1e6));
        }
        sender.sendMessage("Scheduled callbacks only; listener, entity AI, GC and chunk costs need spark. io rows overlap task rows.");
        return 1;
    }
}
