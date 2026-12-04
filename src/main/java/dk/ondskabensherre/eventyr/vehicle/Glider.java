package dk.ondskabensherre.eventyr.vehicle;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The Hang Glider. Held in either hand, it opens by itself when the player falls from a height (or on a right-click
 * in mid-air): a sail model rides on the player's head, visible to everyone. The player glides where they look with
 * a gentle sink; diving trades height for speed, pulling up trades speed for height, and holding the nose up too long
 * stalls the wing. Lit campfires, fire, lava and magma below lift the glider (updrafts), and high above the overworld
 * a slow wind pushes and carries it. While the sail is open there is no fall damage, and the landing is safe too.
 * One timer per open glider; nothing runs for players who are not gliding.
 */
final class Glider {
    private Glider() {}

    static final String ITEM = "hang_glider";

    /** Cruise speed (blocks per tick) the glider settles at in level flight. */
    private static final double CRUISE = 0.42;
    /** Sink per tick in level flight. */
    private static final double SINK = 0.055;
    private static final int[][] COLUMNS = {{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    private static final class Flight {
        ItemDisplay wing;
        double speed;
        double heading;      // degrees, Minecraft yaw
        double bank;         // smoothed turn rate (degrees per tick)
        double lift;
        double liftTarget;
        double vy;           // smoothed vertical speed
        int stall;           // ticks spent nose-up
        int stalled;         // ticks left in a stall
        int age;
        double expected;     // horizontal distance the last velocity should have covered
        Location last;
        boolean inUpdraft;
        boolean closing;
    }

    private static final Map<UUID, Flight> FLIGHTS = new HashMap<>();
    private static final Map<UUID, Long> SAFE = new HashMap<>();
    private static final Set<UUID> FOLDED = new HashSet<>();

    static boolean gliding(Player p) {
        return FLIGHTS.containsKey(p.getUniqueId());
    }

    static boolean holding(Player p) {
        return VFx.is(p.getInventory().getItemInMainHand(), ITEM) || VFx.is(p.getInventory().getItemInOffHand(), ITEM);
    }

    /** True if the player's next fall damage should be cancelled (just landed from a glide). */
    static boolean consumeSafeLanding(Player p) {
        if (gliding(p)) return true;
        Long until = SAFE.remove(p.getUniqueId());
        return until != null && VFx.now() <= until;
    }

    private static boolean canFly(Player p) {
        return p.isOnline() && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR && !p.isOnGround() && !p.isFlying()
                && !p.isGliding() && !p.isInWater() && !p.isInLava() && !p.isInsideVehicle() && !p.isClimbing()
                && !p.isRiptiding() && !p.isSwimming();
    }

    /** Called on movement: opens the glider when a player holding it falls far enough. */
    static void onMove(Player p, double fromY, double toY) {
        if (!FOLDED.isEmpty() && p.isOnGround()) FOLDED.remove(p.getUniqueId());
        if (toY >= fromY || p.getFallDistance() < 2.4f || gliding(p)) return;
        if (FOLDED.contains(p.getUniqueId()) || !holding(p) || !canFly(p)) return;
        open(p, false);
    }

    /** Opens the glider right away if the player holds one and is in the air (jumping off an airship). */
    static boolean launch(Player p) {
        if (gliding(p) || !holding(p) || !canFly(p)) return false;
        open(p, true);
        return true;
    }

    /** Right-click with the glider: open it in mid-air, fold it while gliding. True if the click was used. */
    static boolean click(Player p) {
        if (gliding(p)) {
            close(p, "You fold the glider. Right-click to open it again.", false);
            FOLDED.add(p.getUniqueId());           // no automatic re-opening until the player lands
            return true;
        }
        if (!canFly(p)) {
            VFx.bar(p, "Jump off something high while holding the glider", 0xC8C8C8);
            return false;
        }
        open(p, true);
        return true;
    }

    private static void open(Player p, boolean clicked) {
        Flight f = new Flight();
        Vector v = p.getVelocity();
        double flat = Math.hypot(v.getX(), v.getZ());
        f.speed = Math.max(clicked ? 0.32 : 0.36, Math.min(0.8, flat + 0.1));
        f.vy = v.getY();                                     // the sail catches the fall over a few ticks
        f.heading = p.getLocation().getYaw();
        FLIGHTS.put(p.getUniqueId(), f);
        Location at = p.getLocation().add(0, 2, 0);
        at.setYaw(0);
        at.setPitch(0);
        f.wing = VFx.itemDisplay(at, "veh_glider_wing", "glider");
        f.wing.setViewRange(1.5f);
        f.wing.setInterpolationDuration(1);
        f.wing.setTransformation(transform(f, 0f, 0.15f));
        if (!p.addPassenger(f.wing)) {
            VFx.kill(f.wing);
            f.wing = null;
        } else {
            VFx.later(1, () -> pose(f, 0f, 5));            // the sail snaps open
        }
        Location l = p.getLocation();
        VFx.sound(l, Sound.ITEM_ARMOR_EQUIP_ELYTRA, 1f, 0.8f);
        VFx.sound(l, Sound.BLOCK_WOOL_PLACE, 0.9f, 0.7f);
        VFx.sound(l, Sound.ENTITY_PHANTOM_FLAP, 0.6f, 0.6f);
        l.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 2.2, 0), 8, 0.8, 0.1, 0.8, 0.02);
        p.setFallDistance(0);
        UUID id = p.getUniqueId();
        VFx.loop(1, 1, i -> FLIGHTS.get(id) == f && tick(p, f), () -> {
            if (FLIGHTS.get(id) == f) FLIGHTS.remove(id);
            fold(f);
        });
    }

    /** Ends a flight; landed = touched the ground (the next fall damage is cancelled too). */
    static void close(Player p, String why, boolean landed) {
        Flight f = FLIGHTS.remove(p.getUniqueId());
        if (f == null) return;
        SAFE.put(p.getUniqueId(), VFx.now() + 20);
        p.setFallDistance(0);
        Location l = p.getLocation();
        if (landed) {
            VFx.sound(l, Sound.BLOCK_WOOL_STEP, 1f, 0.8f);
            VFx.sound(l, Sound.ENTITY_PHANTOM_FLAP, 0.5f, 1.3f);
            l.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 0.1, 0), 10, 0.5, 0.05, 0.5, 0.03);
        } else {
            VFx.sound(l, Sound.BLOCK_WOOL_BREAK, 0.8f, 1.0f);
        }
        if (why != null && p.isOnline()) VFx.bar(p, why, 0xC8C8C8);
        fold(f);
    }

    /** The sail folds up over 4 ticks, then goes. */
    private static void fold(Flight f) {
        if (f.closing) return;
        f.closing = true;
        ItemDisplay w = f.wing;
        if (w == null || !w.isValid()) {
            VFx.kill(w);
            return;
        }
        pose(f, 0f, 4, 0.1f);
        VFx.later(4, () -> VFx.kill(w));
    }

    // ------------------------------------------------------------------ flight

    private static boolean tick(Player p, Flight f) {
        if (!p.isOnline() || p.isDead() || !p.isValid()) return false;
        f.age++;
        if (!holding(p)) {
            close(p, "You let go of the glider", false);
            return false;
        }
        if (f.age > 3 && p.isOnGround()) {
            close(p, null, true);
            return false;
        }
        if (!canFly(p) && !p.isOnGround()) {
            close(p, null, false);
            return false;
        }
        // the sail rides on the player's head: put it back if something knocked it off
        if (f.wing != null && (!f.wing.isValid() || !p.equals(f.wing.getVehicle()))) {
            if (f.wing.isValid() && f.wing.getWorld().equals(p.getWorld()) && p.addPassenger(f.wing)) {
                pose(f, 0f, 1);
            } else {
                VFx.kill(f.wing);
                f.wing = null;
            }
        }

        Location loc = p.getLocation();
        World w = loc.getWorld();
        double pitch = VFx.clamp(loc.getPitch(), -55, 65);

        // heading eases toward where the player looks
        double diff = VFx.wrap(loc.getYaw() - f.heading);
        double turn = VFx.clamp(diff * 0.3, -5.5, 5.5);
        if (f.stalled > 0) turn *= 0.3;
        f.heading = VFx.wrap(f.heading + turn);
        f.bank += (turn - f.bank) * 0.25;

        double vy;
        if (f.stalled > 0) {
            f.stalled--;
            vy = -0.48;
            f.speed = Math.min(0.55, f.speed + 0.012);
            if (f.stalled == 0) VFx.bar(p, "Flying again", 0x9FE89F);
        } else {
            double pr = Math.toRadians(pitch);
            f.speed += Math.sin(pr) * 0.03;                 // diving gains speed, climbing bleeds it
            f.speed += (CRUISE - f.speed) * 0.015;          // drag pulls toward cruise speed
            f.speed = VFx.clamp(f.speed, 0.1, 1.0);
            vy = -SINK;
            if (pr > 0) vy -= f.speed * Math.sin(pr) * 0.85;
            else vy += f.speed * Math.sin(-pr) * 0.5;
            if (pitch < -18) f.stall++;
            else f.stall = Math.max(0, f.stall - 2);
            if (f.stall > 30 || (f.speed < 0.15 && pitch < -5)) stall(p, f);
        }

        // updrafts from heat below, checked every 4 ticks
        if (f.age % 4 == 1) {
            f.liftTarget = updraft(w, loc);
            boolean up = f.liftTarget > 0.03;
            if (up && !f.inUpdraft) {
                VFx.sound(loc, Sound.ENTITY_BREEZE_WIND_BURST, 0.5f, 1.4f);
                VFx.bar(p, "Updraft! Circle in it to climb", 0xFFC86A);
            }
            f.inUpdraft = up;
        }
        f.lift += (f.liftTarget - f.lift) * 0.15;
        vy += f.lift;

        // high-altitude wind (overworld only)
        Vector wind = wind(w, loc.getY());
        if (wind.lengthSquared() > 0) vy += 0.03 * Math.min(1, (loc.getY() - 150) / 60.0);
        f.vy += (vy - f.vy) * (f.stalled > 0 ? 0.5 : 0.3);
        vy = f.vy;

        double h = Math.toRadians(f.heading);
        Vector v = new Vector(-Math.sin(h), 0, Math.cos(h)).multiply(f.speed).add(wind);
        v.setY(VFx.clamp(vy, -1.2, 0.55));

        // bumped into a wall: the glider loses its speed
        if (f.last != null && f.last.getWorld() == w && f.age > 5) {
            double moved = Math.hypot(loc.getX() - f.last.getX(), loc.getZ() - f.last.getZ());
            if (f.expected > 0.32 && moved < f.expected * 0.2) {
                f.speed = 0.16;
                VFx.sound(loc, Sound.BLOCK_WOOL_STEP, 1f, 0.6f);
                VFx.sound(loc, Sound.ENTITY_PLAYER_ATTACK_NODAMAGE, 0.6f, 0.7f);
            }
        }
        f.last = loc;
        f.expected = Math.hypot(v.getX(), v.getZ());
        p.setVelocity(v);
        p.setFallDistance(0);

        // looks and sound
        if (f.age % 2 == 0) pose(f, (float) pitch, 2);
        effects(p, f, loc, v);
        if (f.age % 5 == 0) hud(p, f, v);
        return true;
    }

    private static void stall(Player p, Flight f) {
        f.stalled = 22;
        f.stall = 0;
        f.speed *= 0.6;
        Location l = p.getLocation();
        VFx.sound(l, Sound.ENTITY_PHANTOM_FLAP, 1f, 0.5f);
        VFx.sound(l, Sound.BLOCK_WOOL_BREAK, 0.8f, 0.6f);
        l.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 2.2, 0), 6, 0.7, 0.1, 0.7, 0.01);
        VFx.bar(p, "Stall! Point the nose down to pick up speed", 0xFF8A5A);
    }

    /** Lift from the first thing below each of five columns: lit campfires, fire, lava and magma blocks. */
    private static double updraft(World w, Location l) {
        int bx = l.getBlockX(), by = l.getBlockY(), bz = l.getBlockZ();
        double best = 0;
        for (int[] c : COLUMNS) {
            int x = bx + c[0], z = bz + c[1];
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            for (int dy = 0; dy <= 32; dy++) {
                int y = by - dy;
                if (y < w.getMinHeight()) break;
                Block b = w.getBlockAt(x, y, z);
                double heat = heat(b);
                if (heat > 0) {
                    best = Math.max(best, heat * (1 - dy / 36.0));
                    break;
                }
                if (!b.getType().isAir() && !b.isPassable()) break;
            }
        }
        return best;
    }

    private static double heat(Block b) {
        Material m = b.getType();
        return switch (m) {
            // a signal fire (hay bale under the campfire) is the strongest updraft there is
            case CAMPFIRE, SOUL_CAMPFIRE -> b.getBlockData() instanceof Campfire c
                    ? (!c.isLit() ? 0 : c.isSignalFire() ? 0.3 : 0.21) : 0.21;
            case FIRE, SOUL_FIRE -> 0.16;
            case LAVA -> 0.15;
            case MAGMA_BLOCK -> 0.13;
            default -> 0;
        };
    }

    /** A slow wind above y 150 in the overworld: it turns over the day and gusts a little. */
    private static Vector wind(World w, double y) {
        if (w.getEnvironment() != World.Environment.NORMAL || y < 150) return new Vector();
        double k = Math.min(1, (y - 150) / 60.0);
        long t = w.getFullTime();
        double ang = (t / 24000.0) * Math.PI * 2 + Math.sin(t / 1300.0) * 0.7 + (w.getSeed() % 628) / 100.0;
        double strength = 0.025 + 0.05 * k + 0.015 * Math.sin(t / 37.0);
        return new Vector(Math.cos(ang), 0, Math.sin(ang)).multiply(strength);
    }

    private static void effects(Player p, Flight f, Location loc, Vector v) {
        World w = loc.getWorld();
        double speed = Math.hypot(v.getX(), v.getZ());
        if (f.age % 3 == 0 && speed > 0.6) {               // wingtip vortices when fast
            double h = Math.toRadians(f.heading);
            double rx = Math.cos(h) * 1.9, rz = Math.sin(h) * 1.9;
            Location tip = loc.clone().add(0, 2.1, 0);
            w.spawnParticle(Particle.CLOUD, tip.clone().add(rx, 0, rz), 1, 0, 0, 0, 0);
            w.spawnParticle(Particle.CLOUD, tip.clone().add(-rx, 0, -rz), 1, 0, 0, 0, 0);
        }
        if (f.inUpdraft && f.age % 3 == 0) {
            w.spawnParticle(Particle.WHITE_ASH, loc.clone().add(0, -1.5, 0), 6, 0.8, 1.2, 0.8, 0.02);
            w.spawnParticle(Particle.SMOKE, loc.clone().add(0, -2.5, 0), 2, 0.6, 0.3, 0.6, 0.05);
        }
        if (f.age % 10 == 0 && v.getY() > 0 && !f.inUpdraft && loc.getY() > 150) {
            w.spawnParticle(Particle.CLOUD, loc.clone().add(0, 1, 0), 3, 2.0, 0.6, 2.0, 0.04);
        }
        if (f.age % 16 == 0) {
            float pitch = (float) VFx.clamp(0.7 + speed * 0.6, 0.6, 1.5);
            VFx.sound(loc, Sound.ENTITY_PHANTOM_FLAP, (float) VFx.clamp(0.15 + speed * 0.25, 0.15, 0.45), pitch);
        }
        if (Math.abs(f.bank) > 2.5 && f.age % 8 == 0) VFx.sound(loc, Sound.BLOCK_WOOL_STEP, 0.25f, 1.6f);
    }

    private static void hud(Player p, Flight f, Vector v) {
        TextComponent.Builder b = Component.text();
        b.append(Component.text("➶ Glider  ", TextColor.color(0xE8D8B0)));
        b.append(Component.text(String.format(java.util.Locale.ROOT, "%.0f b/s", Math.hypot(v.getX(), v.getZ()) * 20),
                TextColor.color(0xFFFFFF)));
        double vy = v.getY() * 20;
        b.append(Component.text(String.format(java.util.Locale.ROOT, "  %s %.1f", vy >= 0 ? "▲" : "▼", Math.abs(vy)),
                TextColor.color(vy >= 0 ? 0x9FE89F : 0xC8C8C8)));
        if (f.stalled > 0) b.append(Component.text("  STALL", TextColor.color(0xFF5A3A)));
        else if (f.stall > 15) b.append(Component.text("  nose down!", TextColor.color(0xFFB347)));
        else if (f.inUpdraft) b.append(Component.text("  updraft", TextColor.color(0xFFC86A)));
        else if (p.getLocation().getY() > 150 && p.getWorld().getEnvironment() == World.Environment.NORMAL)
            b.append(Component.text("  high wind", TextColor.color(0x9FD8FF)));
        dk.ondskabensherre.eventyr.util.ActionBar.hud(p, b.build());
    }

    // ------------------------------------------------------------------ the sail model

    private static void pose(Flight f, float pitch, int ticks) {
        pose(f, pitch, ticks, 1f);
    }

    private static void pose(Flight f, float pitch, int ticks, float scale) {
        ItemDisplay w = f.wing;
        if (w == null || !w.isValid()) return;
        w.setInterpolationDelay(0);
        w.setInterpolationDuration(ticks);
        w.setTransformation(transform(f, pitch, scale));
    }

    /** Heading, nose tilt (dives nose down) and bank (leans into turns), all in the model's own transform. */
    private static Transformation transform(Flight f, float pitch, float scale) {
        double tilt = f.stalled > 0 ? 28 : VFx.clamp(pitch * 0.4, -18, 24);
        double roll = VFx.clamp(f.bank * 6, -32, 32);
        Quaternionf q = new Quaternionf().rotationY((float) Math.toRadians(-f.heading))
                .rotateX((float) Math.toRadians(tilt))
                .rotateZ((float) Math.toRadians(roll));
        return new Transformation(new Vector3f(0, 0.42f, 0), q, new Vector3f(1.6f * scale), VFx.flip());
    }

    // ------------------------------------------------------------------ lifecycle

    static void forget(Player p) {
        // logging out mid-glide: they rejoin in the air, so keep them safe until they land
        if (gliding(p) && !p.isOnGround()) dk.ondskabensherre.eventyr.util.Travel.guardFall(p);
        close(p, null, false);
        SAFE.remove(p.getUniqueId());
        FOLDED.remove(p.getUniqueId());
    }

    static void shutdown() {
        FLIGHTS.clear();
        SAFE.clear();
        FOLDED.clear();
    }
}
