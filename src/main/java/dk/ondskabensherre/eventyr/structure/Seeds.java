package dk.ondskabensherre.eventyr.structure;

import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * Seeds the newer structures into worlds that were generated before they existed (the populator only ever sees
 * new chunks). For each id in {@link #TARGET} it tops the world up to the wanted count: random spots on a ring around
 * spawn inside the world border, the centre chunk loaded asynchronously and its biome checked first, then the 5x5
 * chunks around it; spots near anything players spent time at (chunk inhabited time) are skipped, so bases are never
 * built over. The normal reservation rules (spacing, max per world, distance from spawn) and the normal site finder
 * apply. One spot is tried at a time, a few per second, so the server never stalls.
 */
final class Seeds {

    private Seeds() {}

    /**
     * New structures whose chests may turn out to be mimics (StructureModule allows mimics only for the crypt and
     * vault generator families; see "Integration needed" in .away/agents/structures.md).
     */
    static final Set<String> MIMICS = Set.of("saltfang_hold", "sunmarket_bazaar", "gearwrights_clockworks",
            "toppled_spire", "gutterfang_warren");

    /** Wanted copies per structure in an already generated world. */
    static final Map<String, Integer> TARGET = targets();

    private static Map<String, Integer> targets() {
        Map<String, Integer> m = new LinkedHashMap<>();
        m.put("driftstone_isles", 4);
        m.put("saltfang_hold", 4);
        m.put("sunmarket_bazaar", 4);
        m.put("drowned_athenaeum", 4);
        m.put("gutterfang_warren", 5);
        m.put("gearwrights_clockworks", 3);
        m.put("ironvale_halt", 4);
        m.put("toppled_spire", 4);
        m.put("mooncap_hollow", 4);
        m.put("cinderwick_lanternworks", 3);
        m.put("soulglass_hospice", 3);
        m.put("basalt_loom", 3);
        m.put("court_of_banked_flame", 2);
        m.put("wayfarers_rest", 4);
        m.put("stormglass_observatory", 3);
        m.put("chorus_waystation", 4);
        m.put("horizon_bastion", 2);
        m.put("starless_orrery", 2);
        m.put("chorus_court", 2);
        m.put("hollow_oak_court", 2);
        m.put("chainbound_tribunal", 2);
        m.put("unblinking_cloister", 2);
        m.put("drowned_belfry", 2);
        return m;
    }

    /** Chunks where players spent more than this many ticks (all players summed) are never built on. */
    private static final long INHABITED_LIMIT = 6000;
    private static final int TRIES_PER_COPY = 160;
    private static final int REACH = 23;
    /** Offsets tried around a candidate spot (all inside the 5x5 loaded chunks). */
    private static final int[][] NUDGE = {{0, 0}, {8, 0}, {-8, 0}, {0, 8}, {0, -8}, {8, 8}, {-8, -8}, {8, -8}, {-8, 8}};

    private static BukkitTask task;
    private static Job job;

    private record Want(StructureDef def, World world, String dim) {}

    private static final class Job {
        final StructureModule module;
        final UUID senderId;
        final boolean console;
        final Consumer<Placement> finish;
        final Deque<Want> queue = new ArrayDeque<>();
        final Map<String, Integer> built = new HashMap<>();
        final Map<String, Integer> failed = new HashMap<>();
        final Random random = new Random();
        int tries;
        boolean waiting;

        Job(StructureModule module, CommandSender s, Consumer<Placement> finish) {
            this.module = module;
            this.senderId = s instanceof Player p ? p.getUniqueId() : null;
            this.console = !(s instanceof Player);
            this.finish = finish;
        }

        void tell(Component c) {
            CommandSender s = console ? Bukkit.getConsoleSender() : senderId == null ? null : Bukkit.getPlayer(senderId);
            if (s != null) s.sendMessage(c);
        }
    }

    static boolean running() {
        return task != null;
    }

    /**
     * Starts seeding (a second call while running reports progress instead). {@code perStructure} overrides the
     * wanted count when positive. {@code finish} completes a placement right away (fills chests); without it the
     * module finishes the placement the next time its chunks load.
     */
    static void start(StructureModule module, CommandSender sender, int perStructure, Consumer<Placement> finish) {
        if (job != null) {
            sender.sendMessage(Component.text("Seeding is running: " + summary(job), NamedTextColor.YELLOW));
            return;
        }
        Job j = new Job(module, sender, finish == null ? p -> { } : finish);
        Map<String, Integer> have = new HashMap<>();
        for (Placement p : module.store().all()) have.merge(p.world + "|" + p.id, 1, Integer::sum);
        for (String dim : new String[]{"overworld", "nether", "end"}) {
            World w = worldFor(dim);
            if (w == null) continue;
            Map<String, StructureDef> defs = new HashMap<>();
            for (StructureDef d : module.defsFor(dim)) defs.put(d.id, d);
            for (Map.Entry<String, Integer> e : TARGET.entrySet()) {
                StructureDef d = defs.get(e.getKey());
                if (d == null) continue;
                int want = perStructure > 0 ? perStructure : e.getValue();
                if (d.max_per_world != null) want = Math.min(want, d.max_per_world);
                for (int i = have.getOrDefault(w.getName() + "|" + d.id, 0); i < want; i++) j.queue.add(new Want(d, w, dim));
            }
        }
        if (j.queue.isEmpty()) {
            sender.sendMessage(Component.text("Every new structure already has its copies.", NamedTextColor.GREEN));
            return;
        }
        job = j;
        sender.sendMessage(Component.text("Seeding " + j.queue.size() + " new structures into the existing worlds"
                + " (skips anywhere players have spent time). Progress follows.", NamedTextColor.YELLOW));
        task = dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.Seeds").runTaskTimer(Eventyr.get(), Seeds::step, 5L, 4L);
    }

    private static World worldFor(String dim) {
        World.Environment env = switch (dim) {
            case "nether" -> World.Environment.NETHER;
            case "end" -> World.Environment.THE_END;
            default -> World.Environment.NORMAL;
        };
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == env) return w;
        return null;
    }

    /** Cancels a running seed job (module disable or reload). */
    static void stop() {
        if (task != null) task.cancel();
        task = null;
        job = null;
    }

    private static String summary(Job j) {
        int b = j.built.values().stream().mapToInt(Integer::intValue).sum();
        int f = j.failed.values().stream().mapToInt(Integer::intValue).sum();
        return b + " built, " + f + " gave up, " + j.queue.size() + " to go";
    }

    private static void step() {
        Job j = job;
        if (j == null || j.waiting) return;
        Want want = j.queue.peek();
        if (want == null) {
            finishJob(j);
            return;
        }
        if (j.tries >= TRIES_PER_COPY) {
            j.queue.poll();
            j.tries = 0;
            j.failed.merge(want.def().id, 1, Integer::sum);
            j.tell(Component.text("No room found for another " + want.def().name + ".", NamedTextColor.GRAY));
            return;
        }
        j.tries++;
        World w = want.world();
        double border = Math.min(j.module.border(want.dim()), w.getWorldBorder().getSize() / 2);
        double floor = "nether".equals(want.dim()) ? 64 : 400;
        double rMin = Math.max(floor, want.def().min_distance_from_spawn == null ? 0 : want.def().min_distance_from_spawn + 32);
        double rMax = border - REACH - ("nether".equals(want.dim()) ? 24 : 96);
        if (rMax <= rMin) {
            j.tries = TRIES_PER_COPY;
            return;
        }
        double a = j.random.nextDouble() * Math.PI * 2;
        double r = Math.sqrt(rMin * rMin + j.random.nextDouble() * (rMax * rMax - rMin * rMin));
        int x = ((int) Math.round(Math.cos(a) * r) & ~15) + 8, z = ((int) Math.round(Math.sin(a) * r) & ~15) + 8;
        j.waiting = true;
        // generate = false: seeding is for land that already exists; the populator covers chunks generated later
        w.getChunkAtAsync(x >> 4, z >> 4, false).whenComplete((center, err) -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.Seeds").runTask(Eventyr.get(), () -> {
            if (job != j) return;
            try {
                if (err != null || center == null || !biomeFits(want, w, x, z) || busy(center)) {
                    j.waiting = false;
                    return;
                }
            } catch (RuntimeException ex) {    // never leave the job waiting forever
                j.waiting = false;
                Eventyr.get().getLogger().warning("Seed step failed: " + ex);
                return;
            }
            List<CompletableFuture<Chunk>> around = new ArrayList<>();
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++) around.add(w.getChunkAtAsync((x >> 4) + dx, (z >> 4) + dz, false));
            CompletableFuture.allOf(around.toArray(new CompletableFuture[0])).whenComplete((v, e2) ->
                    dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.structure.Seeds").runTask(Eventyr.get(), () -> place(j, want, w, x, z, around, e2 == null)));
        }));
    }

    private static boolean biomeFits(Want want, World w, int x, int z) {
        StructureDef def = want.def();
        if (def.anyBiome()) return true;
        int y = "ocean_floor".equals(def.y_mode) || "nether".equals(want.dim()) ? Sites.SEA_LEVEL : w.getHighestBlockYAt(x, z) + 1;
        return def.biomes.contains(w.getBiome(x, y, z).getKey().toString());
    }

    private static boolean busy(Chunk c) {
        return c.getInhabitedTime() > INHABITED_LIMIT;
    }

    /** Signs of players (containers, beds, signs, rails): never seed over them, however short a visit was. */
    private static boolean built(Chunk c) {
        if (!c.getTileEntities(b -> b.getState(false) instanceof org.bukkit.block.Container
                || b.getType().name().endsWith("_BED") || b.getType().name().endsWith("_SIGN"), false).isEmpty()) return true;
        return false;
    }

    private static void place(Job j, Want want, World w, int x, int z, List<CompletableFuture<Chunk>> around, boolean ok) {
        if (job != j) return;
        j.waiting = false;
        if (!ok) return;
        for (CompletableFuture<Chunk> f : around) {
            Chunk c = f.getNow(null);
            if (c == null || busy(c) || built(c)) return;
        }
        for (int dx = -31; dx <= 31; dx += 31) {   // never near the Colosseum
            for (int dz = -31; dz <= 31; dz += 31) {
                if (dk.ondskabensherre.eventyr.colosseum.ColosseumModule.protects(new org.bukkit.Location(w, x + dx, w.getHighestBlockYAt(x + dx, z + dz), z + dz))) return;
            }
        }
        PlacementStore store = j.module.store();
        Placement p = null;
        PlacementStore.Reservation res = null;
        long t0 = System.nanoTime();
        // the site finder rejects slopes, water and the wrong biome; nudging the centre a little often finds a good spot
        for (int[] o : NUDGE) {
            int px = x + o[0], pz = z + o[1];
            res = store.reserve(want.def(), w.getName(), px, pz, REACH);
            if (res == null) continue;
            try {
                p = j.module.build(Canvas.of(w), want.def(), w.getName(), px, pz, new Random(j.random.nextLong()), want.dim(), null);
            } catch (RuntimeException e) {
                Eventyr.get().getLogger().warning("Seeding " + want.def().id + " at " + px + " " + pz + " failed: " + e);
            } finally {
                if (p == null) store.release(res);
            }
            if (p != null) break;
        }
        if (p == null) return;
        store.add(p, res);
        j.finish.accept(p);
        j.queue.poll();
        j.tries = 0;
        j.built.merge(want.def().id, 1, Integer::sum);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        Eventyr.get().getLogger().info("EVENTYR-SEED " + want.def().id + " at " + p.x + " " + p.y + " " + p.z + " (" + ms + " ms)");
        j.tell(Component.text("Placed " + want.def().name + " at " + p.x + " " + p.y + " " + p.z + " (" + summary(j) + ")", NamedTextColor.GREEN));
    }

    private static void finishJob(Job j) {
        String line = "Seeding done: " + summary(j);
        Eventyr.get().getLogger().info("EVENTYR-SEED " + line + " " + j.built);
        j.tell(Component.text(line, NamedTextColor.GREEN));
        stop();
    }
}
