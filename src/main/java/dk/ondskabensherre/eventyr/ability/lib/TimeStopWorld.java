package dk.ondskabensherre.eventyr.ability.lib;

import dk.ondskabensherre.eventyr.Eventyr;
import dk.ondskabensherre.eventyr.Module;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WeatherType;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * What a time stop does to the world itself (owner 2026-11-03: "stop rain mid fall and water flow and all inside
 * range"): water and lava stop flowing, fire stops spreading, burning and going out, and rain hangs in the air.
 * Real rain is drawn by each player's game, so players near the stop see their rain cleared and a field of still
 * raindrops (thin water streaks) in its place until time resumes.
 */
public final class TimeStopWorld implements Module, Listener {

    private record Stop(World w, Location center, double r, long end, org.bukkit.entity.LivingEntity caster, List<BlockDisplay> drops, List<Player> dried) {
        boolean holds(Block b) {
            return b.getWorld().equals(w) && Bukkit.getCurrentTick() < end
                    && b.getLocation().add(0.5, 0.5, 0.5).distanceSquared(center) <= r * r;
        }
    }

    private static final List<Stop> ACTIVE = new ArrayList<>();
    private static final int MAX_DROPS = 110;
    private record Weather(Player player, WeatherType previous, int users) {}
    private static final java.util.Map<java.util.UUID, Weather> WEATHER = new java.util.HashMap<>();

    /** Starts the world freeze for a time stop at {@code center}; it ends on its own after {@code ticks}. */
    public static Runnable begin(Location center, double radius, int ticks, org.bukkit.entity.LivingEntity caster) {
        World w = center.getWorld();
        long end = Bukkit.getCurrentTick() + ticks;
        List<BlockDisplay> drops = new ArrayList<>();
        List<Player> dried = new ArrayList<>();
        if (w.hasStorm()) {
            for (Player p : w.getPlayers()) {
                if (p.getLocation().distanceSquared(center) <= (radius + 24) * (radius + 24)) {
                    Weather old = WEATHER.get(p.getUniqueId());
                    WEATHER.put(p.getUniqueId(), new Weather(p, old == null ? p.getPlayerWeather() : old.previous(), old == null ? 1 : old.users() + 1));
                    p.setPlayerWeather(WeatherType.CLEAR);
                    dried.add(p);
                }
            }
            ThreadLocalRandom r = ThreadLocalRandom.current();
            int budget = Math.max(0, 220 - ACTIVE.stream().mapToInt(s -> s.drops().size()).sum());
            for (int i = 0; i < Math.min(MAX_DROPS, budget); i++) {
                double a = r.nextDouble(Math.PI * 2), d = Math.sqrt(r.nextDouble()) * radius;
                int x = (int) Math.floor(center.getX() + Math.cos(a) * d), z = (int) Math.floor(center.getZ() + Math.sin(a) * d);
                if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
                int top = w.getHighestBlockYAt(x, z);
                double y = Math.max(top + 1, center.getY() - 2) + r.nextDouble(0.3, 9);
                Location at = new Location(w, x + r.nextDouble(), y, z + r.nextDouble());
                float len = (float) r.nextDouble(0.35, 0.7);
                BlockDisplay drop = w.spawn(at, BlockDisplay.class, bd -> {
                    bd.setBlock(Material.LIGHT_BLUE_STAINED_GLASS.createBlockData());
                    bd.setTransformation(new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(0.035f, len, 0.035f), new Quaternionf()));
                    bd.setPersistent(false);
                    bd.setGlowColorOverride(Color.fromRGB(0xBFE6FF));
                    bd.setViewRange(0.6f);
                });
                drops.add(drop);
            }
        }
        Stop s = new Stop(w, center.clone(), radius, end, caster, drops, dried);
        ACTIVE.add(s);
        dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.ability.lib.TimeStopWorld").runTaskLater(Eventyr.get(), () -> finish(s), ticks + 1L);
        return () -> finish(s);
    }

    /** True when this projectile is inside any hostile, still-active field (overlaps are independent). */
    public static boolean frozen(Location at, java.util.UUID caster) {
        if (ACTIVE.isEmpty() || at == null || at.getWorld() == null) return false;
        long now = Bukkit.getCurrentTick();
        for (Stop s : ACTIVE) {
            if (now >= s.end() || !s.w().equals(at.getWorld()) || !s.caster().isValid() || s.caster().isDead()
                    || !s.caster().getWorld().equals(s.w()) || at.distanceSquared(s.center()) > s.r() * s.r()) continue;
            if (TimeStop.stopsProjectile(s.caster(), caster)) return true;
        }
        return false;
    }

    /** Limits a swept step at the first hostile field, so fast shots cannot cross a small field in one tick. */
    public static double travel(Location from, org.bukkit.util.Vector direction, double distance, java.util.UUID caster) {
        if (ACTIVE.isEmpty() || distance <= 0) return distance;
        double length = direction.length();
        if (length < 1e-9) return distance;
        double dx = direction.getX() / length, dy = direction.getY() / length, dz = direction.getZ() / length;
        double limit = distance;
        long now = Bukkit.getCurrentTick();
        for (Stop s : ACTIVE) {
            if (now >= s.end() || !s.w().equals(from.getWorld()) || !s.caster().isValid() || s.caster().isDead()
                    || !s.caster().getWorld().equals(s.w())) continue;
            double x = from.getX() - s.center().getX(), y = from.getY() - s.center().getY(), z = from.getZ() - s.center().getZ();
            double c = x * x + y * y + z * z - s.r() * s.r();
            double b = x * dx + y * dy + z * dz;
            double disc = b * b - c;
            if (disc < 0) continue;
            double entry = c <= 0 ? 0 : -b - Math.sqrt(disc);
            if (entry < 0 || entry > limit || !TimeStop.stopsProjectile(s.caster(), caster)) continue;
            // A tiny step inside avoids floating-point rounding leaving the shot just outside on the next tick.
            limit = Math.min(limit, entry + 1e-6);
        }
        return limit;
    }

    /** Shared pause/marker step for particle-only and display-backed movers. */
    public static boolean paused(Location at, java.util.UUID caster) {
        boolean held = frozen(at, caster);
        if (held) hang(at);
        return held;
    }

    /** A projectile's local clock. Frozen steps never call movement, damage, expiry or impact callbacks. */
    public static java.util.function.IntPredicate projectile(java.util.UUID caster,
            java.util.function.Supplier<Location> position, java.util.function.IntPredicate step) {
        return new java.util.function.IntPredicate() {
            private int age;
            @Override public boolean test(int ignored) {
                Location at = position.get();
                if (frozen(at, caster)) { hang(at); return true; }
                return step.test(age++);
            }
        };
    }

    public static java.util.function.IntPredicate projectilePath(java.util.UUID caster,
            java.util.function.IntFunction<Location> position, java.util.function.IntPredicate step) {
        return new java.util.function.IntPredicate() {
            private int age;
            @Override public boolean test(int ignored) {
                Location at = position.apply(age);
                if (frozen(at, caster)) { hang(at); return true; }
                return step.test(age++);
            }
        };
    }

    private static final org.bukkit.Particle.DustOptions HANG = new org.bukkit.Particle.DustOptions(Color.fromRGB(0xE8DCC4), 0.8f);

    /** Refreshes a stationary marker so particle-only shots remain visible while their timeline is paused. */
    public static void hang(Location at) {
        if (at != null && Bukkit.getCurrentTick() % 4 == 0 && at.isChunkLoaded())
            at.getWorld().spawnParticle(org.bukkit.Particle.DUST, at, 1, 0, 0, 0, 0, HANG);
    }

    private static void finish(Stop s) {
        if (!ACTIVE.remove(s)) return;
        for (BlockDisplay d : s.drops()) if (d.isValid()) d.remove();
        for (Player p : s.dried()) {
            Weather old = WEATHER.get(p.getUniqueId());
            if (old == null) continue;
            if (old.users() > 1) WEATHER.put(p.getUniqueId(), new Weather(p, old.previous(), old.users() - 1));
            else {
                WEATHER.remove(p.getUniqueId());
                if (p.getPlayerWeather() == WeatherType.CLEAR) {
                    if (old.previous() == null) p.resetPlayerWeather(); else p.setPlayerWeather(old.previous());
                }
            }
        }
    }

    private static boolean held(Block b) {
        if (ACTIVE.isEmpty()) return false;
        for (Stop s : new ArrayList<>(ACTIVE)) if (Bukkit.getCurrentTick() > s.end() + 5) finish(s);
        for (Stop s : ACTIVE) if (s.holds(b)) return true;
        return false;
    }

    @Override
    public void disable() {
        for (Stop s : new ArrayList<>(ACTIVE)) finish(s);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (held(e.getBlock()) || held(e.getToBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (held(e.getBlock()) || held(e.getSource())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (held(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFade(BlockFadeEvent e) {
        if (held(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (e.getCause() == BlockIgniteEvent.IgniteCause.SPREAD && held(e.getBlock())) e.setCancelled(true);
    }
}
