package dk.ondskabensherre.eventyr.world;

import dk.ondskabensherre.eventyr.CommandHub;
import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Built-in world pre-generation (no Chunky needed): /pregen start generates every chunk inside the world border of the
 * overworld, the Nether and the End (End capped at 3000 blocks), so Eventyr's structures and ores are placed everywhere
 * before anyone explores. It first runs /structure ensure so every boss arena exists. Chunks load asynchronously, a
 * few at a time, and generation backs off while the server is busy (average tick over 40 ms). Skipping chunks that
 * already exist is capped at a few milliseconds per tick, so a mostly generated world never stalls the main thread.
 * Progress is saved and a
 * run resumes after a restart. Admins see a boss bar. /pregen stop pauses, /pregen status reports.
 */
public final class PregenModule implements Module {

    private static final int MAX_IN_FLIGHT = 24;
    private static final int PER_TICK = 8;
    private static final double BUSY_MS = 40;
    /** Main-thread time per tick for skipping already generated chunks (each check can read a region file). */
    private static final long SCAN_NANOS = 4_000_000, BUSY_SCAN_NANOS = 1_000_000;
    private static final int END_RADIUS = 3000;

    private final List<Job> jobs = new ArrayList<>();
    private int current;
    private boolean running;
    private int inFlight;
    private BukkitTask task;
    private final BossBar bar = BossBar.bossBar(Component.text("Pre-generating the world"), 0f, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
    private long startedMs, doneAtStart;

    private static final class Job {
        final String world;
        final int radiusChunks;
        long index;                       // position in the square spiral
        final long total;

        Job(String world, int radiusChunks, long index) {
            this.world = world;
            this.radiusChunks = radiusChunks;
            this.index = index;
            long side = 2L * radiusChunks + 1;
            this.total = side * side;
        }
    }

    @Override
    public void enable() {
        CommandHub.register(Commands.literal("pregen")
                .requires(s -> s.getSender().hasPermission("eventyr.admin"))
                .executes(ctx -> { status(ctx.getSource().getSender()); return 1; })
                .then(Commands.literal("start").executes(ctx -> { start(ctx.getSource().getSender()); return 1; }))
                .then(Commands.literal("stop").executes(ctx -> { stop(ctx.getSource().getSender(), true); return 1; }))
                .then(Commands.literal("status").executes(ctx -> { status(ctx.getSource().getSender()); return 1; })),
                "Pre-generate the whole world inside the border (admin)");
        load();
        if (running) dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.world.PregenModule").runTaskLater(Eventyr.get(), () -> begin(Bukkit.getConsoleSender()), 200L);
    }

    @Override
    public void disable() {
        if (task != null) task.cancel();
        task = null;
        save();
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
    }

    // ------------------------------------------------------------------ commands

    private void start(CommandSender s) {
        if (running && task != null) { status(s); return; }
        if (jobs.isEmpty() || current >= jobs.size()) plan();
        running = true;
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "structure ensure");
        begin(s);
    }

    private void plan() {
        jobs.clear();
        current = 0;
        for (World w : Bukkit.getWorlds()) {
            if (dk.ondskabensherre.eventyr.pantheon.PantheonModule.owns(w)) continue;
            double half = w.getWorldBorder().getSize() / 2.0;
            int r = (int) Math.min(half, w.getEnvironment() == World.Environment.THE_END ? END_RADIUS : 30_000);
            if (w.getEnvironment() == World.Environment.NORMAL) jobs.addFirst(new Job(w.getName(), r >> 4, 0));
            else jobs.add(new Job(w.getName(), r >> 4, 0));
        }
    }

    private void begin(CommandSender s) {
        startedMs = System.currentTimeMillis();
        doneAtStart = doneChunks();
        if (task != null) task.cancel();
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.world.PregenModule").runTaskTimer(Eventyr.get(), this::tick, 1L, 1L);
        s.sendMessage(Component.text("Pre-generation running: " + describe(), NamedTextColor.GREEN));
        Eventyr.get().getLogger().info("Pregen started: " + describe());
    }

    private void stop(CommandSender s, boolean user) {
        running = !user && running;
        if (task != null) task.cancel();
        task = null;
        save();
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        s.sendMessage(Component.text("Pre-generation paused at " + pct() + "%. /pregen start continues.", NamedTextColor.YELLOW));
    }

    private void status(CommandSender s) {
        if (jobs.isEmpty()) { s.sendMessage(Component.text("No pre-generation yet. /pregen start begins.", NamedTextColor.GRAY)); return; }
        s.sendMessage(Component.text("Pre-generation " + (task != null ? "running" : current >= jobs.size() ? "finished" : "paused")
                + ": " + describe(), NamedTextColor.GOLD));
    }

    // ------------------------------------------------------------------ work

    private void tick() {
        if (current >= jobs.size()) {
            finish();
            return;
        }
        Job j = jobs.get(current);
        World w = Bukkit.getWorld(j.world);
        if (w == null || dk.ondskabensherre.eventyr.pantheon.PantheonModule.owns(w) || j.index >= j.total) {
            if (inFlight == 0) { current++; save(); }
            return;
        }
        boolean busy = Bukkit.getServer().getAverageTickTime() > BUSY_MS;
        int budget = busy ? 1 : PER_TICK;
        // isChunkGenerated on an unloaded chunk reads its region file on this thread; in a world that is mostly
        // generated already (an imported one) an uncapped scan skips thousands per tick and freezes the server
        long deadline = System.nanoTime() + (busy ? BUSY_SCAN_NANOS : SCAN_NANOS);
        while (budget > 0 && inFlight < (busy ? 4 : MAX_IN_FLIGHT) && j.index < j.total && System.nanoTime() < deadline) {
            long[] xz = spiral(j.index++);
            int cx = (int) xz[0], cz = (int) xz[1];
            if (w.isChunkGenerated(cx, cz)) continue;
            budget--;
            inFlight++;
            w.getChunkAtAsync(cx, cz, true).whenComplete((c, err) -> inFlight--);
        }
        if (Bukkit.getCurrentTick() % 40 == 0) bar();
        if (Bukkit.getCurrentTick() % 1200 == 0) save();
    }

    private void finish() {
        if (task != null) task.cancel();
        task = null;
        running = false;
        save();
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        String line = "Pre-generation finished: " + describe();
        Eventyr.get().getLogger().info(line);
        for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission("eventyr.admin")) p.sendMessage(Component.text(line, NamedTextColor.GREEN));
    }

    private void bar() {
        float f = (float) Math.max(0, Math.min(1, pct() / 100.0));
        long done = doneChunks() - doneAtStart;
        double secs = Math.max(1, (System.currentTimeMillis() - startedMs) / 1000.0);
        long left = totalChunks() - doneChunks();
        long eta = done <= 0 ? -1 : (long) (left / (done / secs));
        Job j = current < jobs.size() ? jobs.get(current) : null;
        bar.progress(f);
        bar.name(Component.text("Pre-generating " + (j == null ? "" : j.world) + " · " + pct() + "%"
                + (eta < 0 ? "" : " · ~" + (eta / 60) + " min left")));
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.hasPermission("eventyr.admin")) p.showBossBar(bar);
            else p.hideBossBar(bar);
        }
    }

    /** Square spiral around (0, 0): index 0 is the centre, then rings outward. */
    static long[] spiral(long n) {
        if (n == 0) return new long[]{0, 0};
        long k = (long) Math.ceil((Math.sqrt(n + 1) - 1) / 2);
        long t = 2 * k + 1;
        long m = t * t;
        t = t - 1;
        if (n >= m - t) return new long[]{k - (m - n), -k};
        m -= t;
        if (n >= m - t) return new long[]{-k, -k + (m - n)};
        m -= t;
        if (n >= m - t) return new long[]{-k + (m - n), k};
        return new long[]{k, k - (m - n - t)};
    }

    private long doneChunks() {
        long d = 0;
        for (int i = 0; i < jobs.size(); i++) d += i < current ? jobs.get(i).total : Math.min(jobs.get(i).index, jobs.get(i).total);
        return d;
    }

    private long totalChunks() {
        long t = 0;
        for (Job j : jobs) t += j.total;
        return t;
    }

    private int pct() {
        long t = totalChunks();
        return t == 0 ? 0 : (int) (doneChunks() * 100 / t);
    }

    private String describe() {
        List<String> parts = new ArrayList<>();
        for (int i = 0; i < jobs.size(); i++) {
            Job j = jobs.get(i);
            long done = i < current ? j.total : Math.min(j.index, j.total);
            parts.add(j.world + " r" + (j.radiusChunks << 4) + " " + (done * 100 / Math.max(1, j.total)) + "%");
        }
        return String.join(", ", parts) + " (" + pct() + "% total)";
    }

    // ------------------------------------------------------------------ state

    private File file() {
        return new File(Eventyr.get().getDataFolder(), "pregen.yml");
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("running", running && current < jobs.size());
        y.set("current", current);
        for (int i = 0; i < jobs.size(); i++) {
            Job j = jobs.get(i);
            y.set("jobs." + i + ".world", j.world);
            y.set("jobs." + i + ".radius", j.radiusChunks);
            y.set("jobs." + i + ".index", Math.max(0, j.index - MAX_IN_FLIGHT));   // re-check the last few after a restart
        }
        try {
            y.save(file());
        } catch (IOException e) {
            Eventyr.get().getLogger().warning("Pregen: could not save progress: " + e.getMessage());
        }
    }

    private void load() {
        File f = file();
        if (!f.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        jobs.clear();
        var sec = y.getConfigurationSection("jobs");
        if (sec != null) for (String k : sec.getKeys(false))
            jobs.add(new Job(sec.getString(k + ".world"), sec.getInt(k + ".radius"), sec.getLong(k + ".index")));
        current = y.getInt("current");
        running = y.getBoolean("running") && current < jobs.size();
    }
}
