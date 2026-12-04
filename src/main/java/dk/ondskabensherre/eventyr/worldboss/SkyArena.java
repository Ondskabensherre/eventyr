package dk.ondskabensherre.eventyr.worldboss;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dk.ondskabensherre.eventyr.Eventyr;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

/**
 * A temporary arena in the sky: chosen only where the whole volume is empty air (never touches a player build),
 * assembled in batches, protected while it stands, reachable by a wind updraft from the ground, and finally crumbled
 * away block by block with falling-block displays. Every block it changes is recorded (also to
 * worldboss-arena.json, so a crash is repaired on the next start) and restored exactly.
 */
final class SkyArena implements Ground {

    private static final String RECORD_FILE = "worldboss-arena.json";
    private static final int BUILD_PER_TICK = 450;
    private static final int CHECK_PER_TICK = 30_000;
    private static final int MAX_FALLING = 10;

    final ArenaPlan plan;
    final World world;
    final int cx, cy, cz;
    /** Updraft column: ground position and the floor height it lifts players to. */
    final int ux, uz, groundY;
    private final Map<Long, BlockData> original = new LinkedHashMap<>();
    private final Set<Long> tickets = new HashSet<>();
    private final Deque<Long> buildQueue = new ArrayDeque<>();
    private final Deque<Long> crumbleQueue = new ArrayDeque<>();
    private final List<Falling> falling = new ArrayList<>();
    private final Map<UUID, Long> netCooldown = new HashMap<>();
    private Runnable buildDone, crumbleDone;
    private int crumbleRate;
    private boolean open;
    private long age;

    private record Falling(BlockDisplay display, int born) {}

    private SkyArena(ArenaPlan plan, World world, int cx, int cy, int cz, int ux, int uz, int groundY, Set<Long> tickets) {
        this.plan = plan;
        this.world = world;
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        this.ux = ux;
        this.uz = uz;
        this.groundY = groundY;
        this.tickets.addAll(tickets);
    }

    // ------------------------------------------------------------------ Ground

    @Override public World world() { return world; }

    @Override public Location center() {
        int s = plan.surface(0, 0);
        return new Location(world, cx + 0.5, cy + (s == ArenaPlan.NONE ? 0 : s) + 1, cz + 0.5);
    }

    @Override public int radius() { return plan.radius; }

    @Override public Location stand(int dx, int dz) {
        int s = plan.surface(dx, dz);
        if (s == ArenaPlan.NONE || plan.blocks.containsKey(ArenaPlan.pack(dx, s + 1, dz))
                && plan.blocks.get(ArenaPlan.pack(dx, s + 1, dz)).getMaterial().isSolid()) return null;
        return new Location(world, cx + dx + 0.5, cy + s + 1, cz + dz + 0.5);
    }

    /** Floor height of the arena (absolute y of the center floor block). */
    int floorY() {
        return cy;
    }

    /** Distance hint target for players: the updraft base. */
    Location updraftBase() {
        return new Location(world, ux + 0.5, groundY, uz + 0.5);
    }

    boolean isArenaBlock(Block b) {
        if (b.getWorld() != world) return false;
        return original.containsKey(ArenaPlan.pack(b.getX() - cx, b.getY() - cy, b.getZ() - cz));
    }

    /** True inside the protected box around the arena (no placing, no fluids, no fire). */
    boolean inBox(Block b) {
        if (b.getWorld() != world) return false;
        int dx = b.getX() - cx, dy = b.getY() - cy, dz = b.getZ() - cz;
        int e = plan.extent + 1;
        return Math.abs(dx) <= e && Math.abs(dz) <= e && dy >= plan.minDy - 2 && dy <= plan.maxDy + 8;
    }

    boolean building() {
        return !buildQueue.isEmpty();
    }

    boolean crumbling() {
        return crumbleDone != null;
    }

    // ------------------------------------------------------------------ site search

    /**
     * Looks for an empty spot for {@code plan} near (or above) world spawn; loads the chunks asynchronously and holds
     * them with plugin tickets. Calls {@code done} on the main thread with the arena (not built yet) or null.
     */
    static void find(World w, ArenaPlan plan, boolean aboveSpawn, int minDist, int maxDist, Consumer<SkyArena> done) {
        attempt(w, plan, aboveSpawn, minDist, maxDist, 0, done);
    }

    private static void attempt(World w, ArenaPlan plan, boolean above, int minDist, int maxDist, int n, Consumer<SkyArena> done) {
        if (n >= 14 || !Eventyr.get().isEnabled()) {
            done.accept(null);
            return;
        }
        Location spawn = w.getSpawnLocation();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double a = r.nextDouble() * Math.PI * 2;
        double dist = above ? (n < 3 ? n * 12 : r.nextDouble(16, 40)) : r.nextDouble(minDist, Math.max(minDist + 1, maxDist));
        int x = spawn.getBlockX() + (int) Math.round(Math.cos(a) * dist);
        int z = spawn.getBlockZ() + (int) Math.round(Math.sin(a) * dist);
        int e = plan.extent + 8;
        if (!w.getWorldBorder().isInside(new Location(w, x - e, 64, z - e)) || !w.getWorldBorder().isInside(new Location(w, x + e, 64, z + e))) {
            attempt(w, plan, above, minDist, maxDist, n + 1, done);
            return;
        }
        List<CompletableFuture<?>> loads = new ArrayList<>();
        Set<Long> keys = new HashSet<>();
        for (int c = (x - e) >> 4; c <= (x + e) >> 4; c++) for (int d = (z - e) >> 4; d <= (z + e) >> 4; d++) {
            keys.add(chunkKey(c, d));
            loads.add(w.getChunkAtAsync(c, d));
        }
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).whenComplete((ok, err) -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.SkyArena").runTask(Eventyr.get(), () -> {
            if (err != null || !Eventyr.get().isEnabled()) {
                if (Eventyr.get().isEnabled()) attempt(w, plan, above, minDist, maxDist, n + 1, done);
                else done.accept(null);
                return;
            }
            Set<Long> held = new HashSet<>();
            for (long k : keys) {
                int c = (int) (k >> 32), d = (int) k;
                if (w.getPluginChunkTickets(c, d).contains(Eventyr.get())) continue;
                if (w.addPluginChunkTicket(c, d, Eventyr.get())) held.add(k);
            }
            SkyArena arena = place(w, plan, x, z, held);
            if (arena == null) {
                release(w, held);
                attempt(w, plan, above, minDist, maxDist, n + 1, done);
                return;
            }
            arena.verifyEmpty(empty -> {
                if (empty) done.accept(arena);
                else {
                    arena.releaseTickets();
                    attempt(w, plan, above, minDist, maxDist, n + 1, done);
                }
            });
        }));
    }

    /** Chooses the floor height and updraft spot for an arena at (x, z); null if the terrain is too high. */
    private static SkyArena place(World w, ArenaPlan plan, int x, int z, Set<Long> held) {
        int highest = w.getMinHeight();
        int e = plan.extent + 2;
        for (int dx = -e; dx <= e; dx += 3) for (int dz = -e; dz <= e; dz += 3) {
            highest = Math.max(highest, w.getHighestBlockYAt(x + dx, z + dz, HeightMap.WORLD_SURFACE));
        }
        int floor = Math.max(highest + 26 - plan.minDy, w.getSeaLevel() + 82);
        int ceiling = w.getMaxHeight() - plan.maxDy - 14;
        if (floor > ceiling) floor = ceiling;
        if (floor + plan.minDy <= highest + 6) return null;
        // updraft: the side facing world spawn first, then the others
        Location spawn = w.getSpawnLocation();
        double toSpawn = Math.atan2(spawn.getZ() - z, spawn.getX() - x);
        int best = -1, bx = 0, bz = 0, by = 0;
        for (int i = 0; i < 8; i++) {
            double a = toSpawn + (i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * Math.PI / 4;
            int px = x + (int) Math.round(Math.cos(a) * (plan.radius + 4)), pz = z + (int) Math.round(Math.sin(a) * (plan.radius + 4));
            boolean blocked = false;
            for (long k : plan.blocks.keySet()) {
                if (Math.abs(ArenaPlan.ux(k) + x - px) <= 1 && Math.abs(ArenaPlan.uz(k) + z - pz) <= 1) { blocked = true; break; }
            }
            if (blocked) continue;
            int gy = w.getHighestBlockYAt(px, pz, HeightMap.MOTION_BLOCKING) + 1;
            if (gy >= floor - 12) continue;
            best = i;
            bx = px;
            bz = pz;
            by = gy;
            break;
        }
        if (best < 0) return null;
        return new SkyArena(plan, w, x, floor, z, bx, bz, by, held);
    }

    /** Checks (in batches) that every block of the arena volume is air. */
    private void verifyEmpty(Consumer<Boolean> done) {
        int e = plan.extent;
        int y0 = cy + plan.minDy - 2, y1 = Math.min(world.getMaxHeight() - 1, cy + plan.maxDy + 6);
        int[] cur = {cx - e, cz - e, y0};
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.SkyArena").runTaskTimer(Eventyr.get(), task -> {
            if (!Eventyr.get().isEnabled()) { task.cancel(); return; }
            int n = 0;
            while (n++ < CHECK_PER_TICK) {
                if (cur[0] > cx + e) {
                    task.cancel();
                    done.accept(true);
                    return;
                }
                if (!world.getBlockAt(cur[0], cur[2], cur[1]).getType().isAir()) {
                    task.cancel();
                    done.accept(false);
                    return;
                }
                if (++cur[2] > y1) {
                    cur[2] = y0;
                    if (++cur[1] > cz + e) { cur[1] = cz - e; cur[0]++; }
                }
            }
        }, 1L, 1L);
    }

    // ------------------------------------------------------------------ building

    /** Records the original blocks (and writes the crash record), then assembles the arena outward from the center. */
    void build(Runnable done) {
        List<Long> order = new ArrayList<>(plan.blocks.keySet());
        order.sort(Comparator.comparingDouble((Long k) -> Math.hypot(ArenaPlan.ux(k), ArenaPlan.uz(k)) + (ArenaPlan.uy(k) > 1 ? 40 : 0))
                .thenComparingInt(ArenaPlan::uy));
        for (long k : order) {
            Block b = world.getBlockAt(cx + ArenaPlan.ux(k), cy + ArenaPlan.uy(k), cz + ArenaPlan.uz(k));
            original.put(k, b.getBlockData());
        }
        writeRecord();
        buildQueue.addAll(order);
        buildDone = done;
        open = true;
        world.playSound(center(), Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.AMBIENT, 6f, 0.6f);
    }

    /** Called every tick by the event while the arena exists. */
    void tick() {
        age++;
        if (!buildQueue.isEmpty()) buildStep();
        if (crumbleDone != null) crumbleStep();
        tickFalling();
        if (open && crumbleDone == null) {
            updraft();
            if (age % 3 == 0) drawUpdraft();
            if (age % 10 == 0) beam();
        }
        if (age % 20 == 0) netCooldown.values().removeIf(t -> t < age);
    }

    private void buildStep() {
        int n = 0;
        while (!buildQueue.isEmpty() && n < BUILD_PER_TICK) {
            long k = buildQueue.poll();
            Block b = world.getBlockAt(cx + ArenaPlan.ux(k), cy + ArenaPlan.uy(k), cz + ArenaPlan.uz(k));
            BlockData d = plan.blocks.get(k);
            b.setBlockData(d, false);
            if (n % 70 == 0) {
                world.spawnParticle(Particle.CLOUD, b.getLocation().add(0.5, 1, 0.5), 3, 0.4, 0.3, 0.4, 0.02, null, true);
                world.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 6, 0.4, 0.4, 0.4, 0, d, true);
            }
            n++;
        }
        if (age % 6 == 0) world.playSound(center(), Sound.BLOCK_STONE_PLACE, SoundCategory.BLOCKS, 3f, 0.6f + ThreadLocalRandom.current().nextFloat() * 0.4f);
        if (buildQueue.isEmpty() && buildDone != null) {
            Runnable r = buildDone;
            buildDone = null;
            world.playSound(center(), Sound.BLOCK_RESPAWN_ANCHOR_SET_SPAWN, SoundCategory.AMBIENT, 6f, 0.7f);
            r.run();
        }
    }

    // ------------------------------------------------------------------ the way up (and the net below)

    private void updraft() {
        double top = cy + 1.2;
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            double hx = l.getX() - (ux + 0.5), hz = l.getZ() - (uz + 0.5);
            double h2 = hx * hx + hz * hz;
            if (h2 < 2.6 && l.getY() >= groundY - 1.5 && l.getY() < top + 1.5 && !p.isFlying()) {
                p.setFallDistance(0);
                if (l.getY() < top - 0.5) {
                    p.setVelocity(new Vector(-hx * 0.08, Math.min(1.1, 0.75 + (top - l.getY()) * 0.01), -hz * 0.08));
                    if (age % 4 == 0) world.spawnParticle(Particle.GUST, l.clone().add(0, 0.5, 0), 1, 0.2, 0.2, 0.2, 0);
                } else {
                    Vector in = new Vector(cx + 0.5 - l.getX(), 0, cz + 0.5 - l.getZ());
                    if (in.lengthSquared() > 1e-4) in.normalize();
                    p.setVelocity(in.multiply(0.95).setY(0.42));
                    p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 40, 0, true, false, true));
                    world.playSound(l, Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.PLAYERS, 0.8f, 1.2f);
                }
                continue;
            }
            // safety net: falling off the arena is slowed (you have to climb back up the updraft)
            double cxh = l.getX() - (cx + 0.5), czh = l.getZ() - (cz + 0.5);
            double reach = plan.extent + 14;
            if (cxh * cxh + czh * czh < reach * reach && l.getY() < cy - 4 && l.getY() > cy - 70
                    && p.getVelocity().getY() < -0.55 && !p.isGliding() && !p.isFlying()) {
                Long until = netCooldown.get(p.getUniqueId());
                if (until != null && until > age) continue;
                netCooldown.put(p.getUniqueId(), age + 160);
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 200, 0, true, false, true));
                world.spawnParticle(Particle.CLOUD, l, 18, 0.6, 0.3, 0.6, 0.05);
                p.sendActionBar(net.kyori.adventure.text.Component.text("The wind catches you - ride the updraft back up!",
                        net.kyori.adventure.text.format.TextColor.color(0xBFE6FF)));
            }
        }
    }

    private void drawUpdraft() {
        double h = cy + 1 - groundY;
        double base = groundY;
        double spin = age * 0.25;
        int n = (int) Math.min(48, h / 2.2);
        for (int i = 0; i < n; i++) {
            double y = base + h * i / n;
            double a = spin + i * 0.7;
            world.spawnParticle(Particle.CLOUD, ux + 0.5 + Math.cos(a) * 0.9, y, uz + 0.5 + Math.sin(a) * 0.9, 1, 0, 0.1, 0, 0.0, null, true);
        }
        if (age % 21 == 0) world.spawnParticle(Particle.GUST_EMITTER_SMALL, ux + 0.5, groundY + 0.3, uz + 0.5, 1, 0, 0, 0, 0, null, true);
        if (age % 40 == 0) world.playSound(new Location(world, ux, groundY, uz), Sound.ENTITY_BREEZE_IDLE_GROUND, SoundCategory.AMBIENT, 1.4f, 0.6f);
    }

    private void beam() {
        Particle.DustOptions dust = new Particle.DustOptions(Color.fromRGB(0xFFF2B0), 3.0f);
        for (int i = 0; i < 22; i++) {
            double y = cy + plan.maxDy + 4 + i * 4;
            if (y > world.getMaxHeight() + 30) break;
            world.spawnParticle(Particle.DUST, cx + 0.5, y, cz + 0.5, 1, 0.15, 0.6, 0.15, 0, dust, true);
        }
        Particle.DustOptions guide = new Particle.DustOptions(Color.fromRGB(0xBFE6FF), 2.2f);
        for (int i = 0; i < 6; i++) world.spawnParticle(Particle.DUST, ux + 0.5, groundY + 1 + i * 1.5, uz + 0.5, 1, 0.3, 0.3, 0.3, 0, guide, true);
    }

    // ------------------------------------------------------------------ crumbling

    /** Animated removal: decorations first, then the floor from the rim inward, the underside last. */
    void crumble(Runnable done) {
        buildQueue.clear();
        open = false;
        List<Long> order = new ArrayList<>(original.keySet());
        order.sort(Comparator.comparingInt((Long k) -> ArenaPlan.uy(k) > 0 ? 0 : 1)
                .thenComparingDouble((Long k) -> -Math.hypot(ArenaPlan.ux(k), ArenaPlan.uz(k)))
                .thenComparingInt((Long k) -> -ArenaPlan.uy(k)));
        crumbleQueue.clear();
        crumbleQueue.addAll(order);
        crumbleRate = Math.max(40, order.size() / 220);
        crumbleDone = done;
        catchPlayers(600);
        world.playSound(center(), Sound.ENTITY_WARDEN_EMERGE, SoundCategory.AMBIENT, 4f, 0.5f);
    }

    private void crumbleStep() {
        if (age % 20 == 0) catchPlayers(200);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int n = 0;
        while (!crumbleQueue.isEmpty() && n < crumbleRate) {
            long k = crumbleQueue.poll();
            Block b = world.getBlockAt(cx + ArenaPlan.ux(k), cy + ArenaPlan.uy(k), cz + ArenaPlan.uz(k));
            BlockData was = b.getBlockData();
            b.setBlockData(original.get(k), false);
            if (!was.getMaterial().isAir()) {
                if (n % 9 == 0) world.spawnParticle(Particle.BLOCK, b.getLocation().add(0.5, 0.5, 0.5), 5, 0.3, 0.3, 0.3, 0, was, true);
                if (falling.size() < MAX_FALLING && r.nextInt(Math.max(1, crumbleRate / 2)) == 0) fall(b.getLocation(), was);
            }
            n++;
        }
        if (age % 5 == 0) {
            Sound s = r.nextBoolean() ? Sound.BLOCK_DEEPSLATE_BREAK : Sound.BLOCK_GRAVEL_BREAK;
            world.playSound(center(), s, SoundCategory.BLOCKS, 4f, 0.5f + r.nextFloat() * 0.3f);
        }
        if (crumbleQueue.isEmpty()) {
            Runnable d = crumbleDone;
            crumbleDone = null;
            finish();
            if (d != null) d.run();
        }
    }

    private void fall(Location at, BlockData data) {
        BlockDisplay d = world.spawn(at, BlockDisplay.class, bd -> {
            bd.setPersistent(false);
            bd.addScoreboardTag(WorldBossModule.TAG);
            bd.setBlock(data);
            bd.setTeleportDuration(3);
            bd.setInterpolationDuration(30);
            bd.setViewRange(4f);
            bd.setBrightness(new Display.Brightness(12, 12));
        });
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.SkyArena").runTask(Eventyr.get(), () -> {
            if (!d.isValid()) return;
            d.setInterpolationDelay(0);
            ThreadLocalRandom r = ThreadLocalRandom.current();
            d.setTransformation(new Transformation(new Vector3f(0.1f, -0.2f, 0.1f),
                    new Quaternionf().rotateXYZ(r.nextFloat() * 2 - 1, r.nextFloat() * 2 - 1, r.nextFloat() * 2 - 1),
                    new Vector3f(0.5f), new Quaternionf()));
        });
        falling.add(new Falling(d, (int) age));
    }

    private void tickFalling() {
        for (Iterator<Falling> it = falling.iterator(); it.hasNext(); ) {
            Falling f = it.next();
            int t = (int) age - f.born();
            if (!f.display().isValid() || t > 34) {
                f.display().remove();
                it.remove();
                continue;
            }
            if (t % 3 == 0) f.display().teleport(f.display().getLocation().subtract(0, 0.25 + t * 0.08, 0));
        }
    }

    /** Slow falling for everyone standing on or hanging around the arena. */
    private void catchPlayers(int ticks) {
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - cx, dz = l.getZ() - cz;
            if (dx * dx + dz * dz > (plan.extent + 6.0) * (plan.extent + 6.0)) continue;
            if (l.getY() < cy - 30 || l.getY() > cy + 40) continue;
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, ticks, 0, true, false, true));
        }
    }

    // ------------------------------------------------------------------ restore

    /** Restores every recorded block immediately (disable / stop). */
    void restoreNow() {
        buildQueue.clear();
        crumbleQueue.clear();
        crumbleDone = null;
        if (open || !original.isEmpty()) catchPlayers(400);
        for (Map.Entry<Long, BlockData> e : original.entrySet()) {
            long k = e.getKey();
            int x = cx + ArenaPlan.ux(k), z = cz + ArenaPlan.uz(k);
            world.getBlockAt(x, cy + ArenaPlan.uy(k), z).setBlockData(e.getValue(), false);
        }
        finish();
    }

    private void finish() {
        open = false;
        for (Falling f : falling) f.display().remove();
        falling.clear();
        original.clear();
        deleteRecord();
        releaseTickets();
    }

    void releaseTickets() {
        release(world, tickets);
        tickets.clear();
    }

    private static void release(World w, Set<Long> keys) {
        for (long k : keys) w.removePluginChunkTicket((int) (k >> 32), (int) k, Eventyr.get());
    }

    private static long chunkKey(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    // ------------------------------------------------------------------ crash record

    private static Path recordPath() {
        return Eventyr.get().getDataPath().resolve(RECORD_FILE);
    }

    private void writeRecord() {
        JsonObject o = new JsonObject();
        o.addProperty("world", world.getName());
        o.addProperty("x", cx);
        o.addProperty("y", cy);
        o.addProperty("z", cz);
        Map<String, JsonArray> byData = new LinkedHashMap<>();
        for (Map.Entry<Long, BlockData> e : original.entrySet()) {
            byData.computeIfAbsent(e.getValue().getAsString(), s -> new JsonArray()).add(e.getKey());
        }
        JsonObject blocks = new JsonObject();
        byData.forEach(blocks::add);
        o.add("blocks", blocks);
        String text = o.toString();
        try {
            Files.writeString(recordPath(), text, StandardCharsets.UTF_8);
        } catch (IOException ex) {
            Eventyr.get().getLogger().warning("World boss: could not write the arena record: " + ex.getMessage());
        }
    }

    private static void deleteRecord() {
        try {
            Files.deleteIfExists(recordPath());
        } catch (IOException ignored) { }
    }

    /** If the server stopped while an arena stood (crash), restores it from worldboss-arena.json. */
    static void recover() {
        Path p = recordPath();
        if (!Files.exists(p)) return;
        JsonObject o;
        try {
            o = JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception ex) {
            Eventyr.get().getLogger().warning("World boss: arena record unreadable, deleting it: " + ex.getMessage());
            deleteRecord();
            return;
        }
        World w = Bukkit.getWorld(o.get("world").getAsString());
        if (w == null) return;
        int x = o.get("x").getAsInt(), y = o.get("y").getAsInt(), z = o.get("z").getAsInt();
        Map<Long, BlockData> blocks = new LinkedHashMap<>();
        Set<Long> chunks = new HashSet<>();
        for (Map.Entry<String, com.google.gson.JsonElement> e : o.getAsJsonObject("blocks").entrySet()) {
            BlockData d;
            try { d = Bukkit.createBlockData(e.getKey()); } catch (IllegalArgumentException ex) { d = Material.AIR.createBlockData(); }
            for (var k : e.getValue().getAsJsonArray()) {
                long key = k.getAsLong();
                blocks.put(key, d);
                chunks.add(chunkKey((x + ArenaPlan.ux(key)) >> 4, (z + ArenaPlan.uz(key)) >> 4));
            }
        }
        List<CompletableFuture<?>> loads = new ArrayList<>();
        for (long c : chunks) loads.add(w.getChunkAtAsync((int) (c >> 32), (int) c));
        CompletableFuture.allOf(loads.toArray(CompletableFuture[]::new)).whenComplete((ok, err) -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.worldboss.SkyArena").runTask(Eventyr.get(), () -> {
            for (Map.Entry<Long, BlockData> e : blocks.entrySet()) {
                long k = e.getKey();
                w.getBlockAt(x + ArenaPlan.ux(k), y + ArenaPlan.uy(k), z + ArenaPlan.uz(k)).setBlockData(e.getValue(), false);
            }
            deleteRecord();
            Eventyr.get().getLogger().info("World boss: restored " + blocks.size() + " blocks of an interrupted arena at " + x + " " + y + " " + z);
        }));
    }
}
