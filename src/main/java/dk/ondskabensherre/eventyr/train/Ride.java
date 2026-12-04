package dk.ondskabensherre.eventyr.train;

import dk.ondskabensherre.eventyr.Eventyr;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;

/**
 * One ride from a station to a spot. The train comes in on rails that rise out of the ground, the rider is lifted
 * into the observation car, the train winds up a glowing helix to cruising height and rushes off. A few seconds
 * into the cruise the line near the destination is loaded (only there: the train never crosses the land between),
 * then a white flash "warps" the train to an approach close to the destination, where it glides in, stops over the
 * landing spot, opens the floor and drops the rider with slow falling. 12-20 s in all.
 */
final class Ride {

    enum Phase { ARRIVE, BOARD, CLIMB, CRUISE, WARP, MOUNT, APPROACH, STOP, DEPART, ENDING }

    static final double TOP_MIN = 215, TOP_MAX = 300, MAX_SPEED = 2.2, ACCEL = 0.05;
    private static final int ARRIVE_TICKS = 40, BOARD_TICKS = 20, CRUISE_MIN = 40, CRUISE_MAX = 160;
    private static final int APPROACH_TICKS = 70, APPROACH_LEN = 80, LEAD = 40, AWAY = 80;
    private static final int GLOW = 0x7FE9FF;

    private final TrainModule module;
    final Player rider;
    final Station station;
    final Location land;
    final boolean paid;
    dk.ondskabensherre.eventyr.util.ReturnTickets.Ticket returnTicket;
    private final Vector heading;
    private final List<Long> tickets = new ArrayList<>();

    private Phase phase = Phase.ARRIVE;
    private int t, pt;
    private double s, v, sStart;
    private TrainPath path;
    private TrainModel model;
    private boolean approachReady, ejecting, aboard, warped, delivered;
    private String abortReason;
    private boolean abortRefund;

    Ride(TrainModule module, Player rider, Station station, Location land, boolean paid) {
        this.module = module;
        this.rider = rider;
        this.station = station;
        this.land = land;
        this.paid = paid;
        Vector h = land.toVector().subtract(station.stop()).setY(0);
        heading = h.lengthSquared() < 1 ? station.forward() : h.normalize();
    }

    // ------------------------------------------------------------------ start

    void start() {
        Vector f = station.forward().normalize();
        Vector nose = station.stop().add(f.clone().multiply(TrainModel.SEAT));
        double top = Math.min(TOP_MAX, Math.max(TOP_MIN, nose.getY() + 60));
        path = TrainPath.origin(nose, f, station.side(), heading, top, 90, 700);
        s = path.mark1 - 50;
        World w = station.bukkitWorld();
        Vector p0 = path.at(s);
        model = new TrainModel(new Location(w, p0.getX(), p0.getY(), p0.getZ()));
        model.pose(path, s, 0);
        Location st = new Location(w, station.sx(), station.sy(), station.sz());
        whistle(st, 0.8f);
    }

    boolean aboard() {
        return aboard;
    }

    boolean ejecting() {
        return ejecting;
    }

    Phase phase() {
        return phase;
    }

    /** True once the rider is at the destination side (after the warp). */
    boolean warped() {
        return warped;
    }

    // ------------------------------------------------------------------ the tick

    /** One tick; false when the ride is over and everything is gone. */
    boolean tick() {
        t++;
        pt++;
        if (abortReason != null && phase != Phase.ENDING) {
            String why = abortReason;
            abortReason = null;
            abort(why, abortRefund);
        }
        if (phase != Phase.ENDING && phase != Phase.DEPART && !checkRider()) return phase != Phase.ENDING || pt < 12;
        switch (phase) {
            case ARRIVE -> arrive();
            case BOARD -> board();
            case CLIMB -> climb();
            case CRUISE -> cruise();
            case WARP -> warp();
            case MOUNT -> mountWait();
            case APPROACH -> approach();
            case STOP -> stop();
            case DEPART -> depart();
            case ENDING -> {
                if (pt >= 12) {
                    finish();
                    return false;
                }
            }
        }
        if (model != null && !model.valid() && phase != Phase.ENDING) {
            abort("The train was lost on the line.", true);
        }
        return true;
    }

    private void go(Phase next) {
        phase = next;
        pt = 0;
    }

    private boolean onSeat() {
        org.bukkit.entity.Entity v = rider.getVehicle();
        return v != null && model != null && v.getUniqueId().equals(model.seat().getUniqueId());
    }

    /** The rider must still be with us while seated. */
    private boolean checkRider() {
        if (!rider.isOnline() || rider.isDead()) {
            abort(null, false);
            return false;
        }
        if (aboard && !onSeat()) {
            Location seat = model.seatLocation();
            aboard = false;
            if (!rider.getWorld().equals(seat.getWorld()) || rider.getLocation().distanceSquared(seat) > 24 * 24) {
                // moved away by something else (a command, a teleport): just end the ride where they are
                module.safeFall(rider);
                endQuietly();
            } else {
                abort("You stepped off the train.", false);
            }
            return false;
        }
        return true;
    }

    private void arrive() {
        double u = Math.min(1, pt / (double) ARRIVE_TICKS);
        double ease = 1 - Math.pow(1 - u, 3);
        double sNew = path.mark1 - 50 + 50 * ease;
        v = sNew - s;
        s = sNew;
        model.rails(path, path.mark1 - TrainModel.END - TrainModel.RAIL, station.ry() - 0.5, 1);
        model.pose(path, s, v);
        Location at = here();
        if (pt == 26) {
            sound(at, Sound.BLOCK_GRINDSTONE_USE, 0.9f, 1.6f);
            sound(at, Sound.BLOCK_FIRE_EXTINGUISH, 0.6f, 0.7f);
        }
        if (pt >= ARRIVE_TICKS) {
            Location st = new Location(at.getWorld(), station.sx(), station.sy(), station.sz());
            at.getWorld().spawnParticle(Particle.CLOUD, st.clone().add(0, 0.6, 0), 30, 2.5, 0.3, 2.5, 0.04, null, true);
            sound(st, Sound.BLOCK_FIRE_EXTINGUISH, 1f, 0.6f);
            sound(st, Sound.BLOCK_BELL_USE, 1f, 1.2f);
            go(Phase.BOARD);
        }
    }

    private void board() {
        model.rails(path, path.mark1 - TrainModel.END - TrainModel.RAIL, station.ry() - 0.5, 1);
        model.pose(path, s, 0);
        if (pt == 1) {
            String refusal = module.travelBlock(rider, false);
            if (refusal != null) { abort(refusal, true); return; }
            Location back = station.back();
            if (back != null && (!rider.getWorld().equals(back.getWorld()) || rider.getLocation().distanceSquared(back) > 20 * 20)) {
                abort("You left the platform before the train came.", true);
                return;
            }
            if (rider.isInsideVehicle()) {   // pulling them off would leave their horse or boat behind at the station
                rider.sendMessage(Component.text("Get off your mount first. Your ticket is refunded.", NamedTextColor.GOLD));
                if (paid) module.refund(rider);
                endQuietly();   // no teleport back: that too would pull them off the mount
                return;
            }
            Location seat = model.seatLocation();
            beam(rider.getLocation().add(0, 1, 0), seat);
            rider.setRotation(TrainModel.yaw(station.forward()), 0);
            if (!model.seat().addPassenger(rider)) {
                abort("The carriage door is stuck. Try again.", true);
                return;
            }
            aboard = true;
            module.safeFall(rider);   // a crash at cruising height must not mean a deadly fall on rejoin
            sound(seat, Sound.BLOCK_BEACON_POWER_SELECT, 0.8f, 1.6f);
            rider.showTitle(Title.title(Component.empty(),
                    Component.text("Next stop: " + land.getBlockX() + ", " + land.getBlockZ(), TextColor.color(0xFFE08A)),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(1600), Duration.ofMillis(400))));
        }
        if (pt == 8) whistle(here(), 1.4f);
        if (pt >= BOARD_TICKS) go(Phase.CLIMB);
    }

    private void climb() {
        v = Math.min(MAX_SPEED, v + ACCEL);
        s += v;
        model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, v);
        streaks(0.5 + v * 0.6, false);
        hud();
        if (pt == 20) rider.playSound(rider, Sound.ITEM_ELYTRA_FLYING, SoundCategory.NEUTRAL, 0.35f, 1.2f);
        if (s >= path.mark2) {
            go(Phase.CRUISE);
            preloadApproach();
            whistle(here(), 1.0f);
            rider.playSound(rider, Sound.ITEM_ELYTRA_FLYING, SoundCategory.NEUTRAL, 0.8f, 0.9f);
            module.overlay(rider, TrainModule.RUSH, 0x9FDFFF, 2, CRUISE_MAX, 6);
        }
    }

    private void cruise() {
        v = MAX_SPEED;
        s += v;
        model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, v);
        streaks(2.6, true);
        hud();
        if (pt >= CRUISE_MIN && approachReady) {
            go(Phase.WARP);
        } else if (pt >= CRUISE_MAX) {
            abort("The line ahead is not ready. Your emerald is back.", true);
        }
    }

    private void warp() {
        s += v;
        model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, v);
        Location eye = rider.getEyeLocation();
        Vector f = path.dir(s);
        // a tunnel of light rushing past: rings of end rods ahead that stream back and outward
        int n = 10 + pt * 2;
        for (int i = 0; i < n; i++) {
            double a = ThreadLocalRandom.current().nextDouble() * Math.PI * 2;
            Vector side = perp(f, a);
            Location p = eye.clone().add(f.clone().multiply(7)).add(side.clone().multiply(2.5));
            Vector vel = f.clone().multiply(-1.4).add(side.multiply(0.35));
            rider.spawnParticle(Particle.END_ROD, p, 0, vel.getX(), vel.getY(), vel.getZ(), 1.0);
        }
        if (pt == 1) {
            rider.playSound(rider, Sound.BLOCK_BEACON_POWER_SELECT, SoundCategory.NEUTRAL, 1f, 0.6f);
            rider.playSound(rider, Sound.ITEM_TRIDENT_RIPTIDE_3, SoundCategory.NEUTRAL, 0.9f, 0.8f);
        }
        if (pt == 4) rider.playSound(rider, Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.NEUTRAL, 1f, 0.7f);
        if (pt == 7) {
            module.overlay(rider, TrainModule.FLASH, 0xE8F6FF, 3, 6, 18);
            rider.playSound(rider, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.NEUTRAL, 1f, 0.5f);
            rider.playSound(rider, Sound.BLOCK_BEACON_ACTIVATE, SoundCategory.NEUTRAL, 1f, 2f);
        }
        if (pt == 10) cut();
    }

    /** Behind the white flash: the old train vanishes and a new one waits on the approach to the destination. */
    private void cut() {
        World w = land.getWorld();
        ejecting = true;
        rider.leaveVehicle();
        ejecting = false;
        aboard = false;
        model.remove();
        double hover = land.getY() + 22;
        TrainPath probe = TrainPath.arrival(new Vector(land.getX(), hover, land.getZ()), heading, hover, LEAD, APPROACH_LEN, AWAY);
        for (double d = probe.mark1; d <= probe.mark2; d += 4) {
            Vector p = probe.at(d);
            hover = Math.max(hover, Landing.ground(w, p.getBlockX(), p.getBlockZ()) + 8);
        }
        hover = Math.min(TOP_MAX - 20, hover);
        double startY = Math.min(TOP_MAX, hover + 30);
        path = TrainPath.arrival(new Vector(land.getX(), hover, land.getZ()), heading, startY, LEAD, APPROACH_LEN, AWAY);
        sStart = path.mark1 + TrainModel.SEAT;
        s = sStart;
        Vector p0 = path.at(s);
        model = new TrainModel(new Location(w, p0.getX(), p0.getY(), p0.getZ()));
        model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, v);
        warped = true;
        module.safeFall(rider);
        Location to = model.seatLocation();
        to.setYaw(TrainModel.yaw(heading));
        to.setPitch(rider.getLocation().getPitch());
        go(Phase.MOUNT);
        rider.teleportAsync(to, PlayerTeleportEvent.TeleportCause.PLUGIN).thenAccept(ok -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.Ride").runTask(Eventyr.get(), () -> {
            if (phase != Phase.MOUNT) return;
            if (!ok || !rider.isOnline() || !model.valid() || !model.seat().addPassenger(rider)) {
                abort("The warp failed. Your emerald is back.", true);
                return;
            }
            aboard = true;
            go(Phase.APPROACH);
        }));
    }

    private void mountWait() {
        model.pose(path, s, v);
        if (pt > 60) abort("The warp failed. Your emerald is back.", true);
    }

    private void approach() {
        double end = path.mark2 + TrainModel.SEAT;
        double u = Math.min(1, pt / (double) APPROACH_TICKS);
        double sNew = sStart + (end - sStart) * (1 - (1 - u) * (1 - u));
        v = sNew - s;
        s = sNew;
        model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, v);
        streaks(0.4 + v * 0.9, false);
        hud();
        if (pt == 1) {
            rider.playSound(rider, Sound.ENTITY_BREEZE_WIND_BURST, SoundCategory.NEUTRAL, 0.8f, 1.2f);
            whistle(here(), 1.2f);
        }
        if (pt == APPROACH_TICKS - 22) {
            sound(here(), Sound.BLOCK_GRINDSTONE_USE, 1f, 1.5f);
            sound(here(), Sound.BLOCK_FIRE_EXTINGUISH, 0.8f, 0.8f);
        }
        if (pt >= APPROACH_TICKS) go(Phase.STOP);
    }

    private void stop() {
        model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, 0);
        Location seat = model.seatLocation();
        if (pt == 1) {
            seat.getWorld().spawnParticle(Particle.CLOUD, seat, 25, 1.5, 0.4, 1.5, 0.05, null, true);
            sound(seat, Sound.BLOCK_FIRE_EXTINGUISH, 1f, 0.6f);
            sound(seat, Sound.BLOCK_BELL_USE, 0.9f, 1.4f);
        }
        if (pt == 5) {
            model.setHatch(true, 4);
            sound(seat, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1f, 0.7f);
            sound(seat, Sound.BLOCK_CHAIN_PLACE, 0.8f, 0.6f);
        }
        if (pt == 9) drop();
        if (pt >= 14) {
            whistle(here(), 1.3f);
            go(Phase.DEPART);
        }
    }

    private void drop() {
        delivered = true;
        ejecting = true;
        rider.leaveVehicle();
        ejecting = false;
        aboard = false;
        module.safeFall(rider);
        rider.setVelocity(new Vector(0, -0.15, 0));
        Location at = rider.getLocation();
        at.getWorld().spawnParticle(Particle.DUST, at.clone().add(0, 1, 0), 20, 0.4, 0.6, 0.4, 0,
                new Particle.DustOptions(Color.fromRGB(GLOW), 1.3f), true);
        rider.showTitle(Title.title(Component.text("Arrived", TextColor.color(0x7FE9FF)),
                Component.text(land.getBlockX() + ", " + land.getBlockZ() + "  ·  mind the drop", NamedTextColor.GRAY),
                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1800), Duration.ofMillis(500))));
        module.arrived(this);
    }

    private void depart() {
        v = Math.min(1.6, v + 0.045);
        s += v;
        if (pt < 25) model.rails(path, s - TrainModel.END - TrainModel.RAIL, Double.NaN, 0);
        model.pose(path, s, v);
        if (pt == 6) model.setHatch(false, 6);
        if (pt == 26) model.fade(16);
        if (pt >= 44) {
            finish();
            go(Phase.ENDING);
            pt = 99;
        }
    }

    // ------------------------------------------------------------------ preloading the far end

    /** Loads (async) the chunks under the approach line near the destination and keeps them until the ride ends. */
    private void preloadApproach() {
        World w = land.getWorld();
        List<CompletableFuture<?>> all = new ArrayList<>();
        java.util.Set<Long> keys = new java.util.LinkedHashSet<>();
        for (double d = -(APPROACH_LEN + LEAD + TrainModel.END); d <= AWAY * 0.4; d += 8) {
            Vector p = new Vector(land.getX(), 0, land.getZ()).add(heading.clone().multiply(d));
            keys.add(TrainModule.chunkKey(p.getBlockX() >> 4, p.getBlockZ() >> 4));
        }
        for (long k : keys) {
            int cx = (int) (k >> 32), cz = (int) k;
            all.add(w.getChunkAtAsync(cx, cz).thenAccept(c -> dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.Ride").runTask(Eventyr.get(), () -> {
                if (phase == Phase.ENDING) return;
                module.ticket(w, cx, cz);
                tickets.add(k);
            })));
        }
        CompletableFuture.allOf(all.toArray(new CompletableFuture[0])).whenComplete((x, err) ->
                dk.ondskabensherre.eventyr.Perf.scheduler("dk.ondskabensherre.eventyr.train.Ride").runTaskLater(Eventyr.get(), () -> approachReady = err == null, 2L));
    }

    void addTicket(long k) {
        tickets.add(k);
    }

    // ------------------------------------------------------------------ ending

    /** Asks the ride to stop at its next tick (from an event handler). */
    void requestAbort(String reason, boolean refund) {
        abortReason = reason;
        abortRefund = refund;
    }

    /**
     * Cancels the ride: the rider (if online) is set down safely at the station; {@code why} is told to them, the
     * emerald comes back if {@code refund}. A null {@code why} means they left the game: no teleport, they keep
     * slow falling and the fall-damage guard over the relog.
     */
    void abort(String why, boolean refund) {
        if (phase == Phase.ENDING) return;
        if (delivered) {
            endQuietly();
            return;
        }
        boolean was = aboard;
        aboard = false;
        if (rider.isOnline() && onSeat()) {
            ejecting = true;
            rider.leaveVehicle();
            ejecting = false;
        }
        if (why == null) {
            if (was) module.safeFall(rider);
        } else if (rider.isOnline()) {
            module.safeFall(rider);
            Location back = station.back();
            if (back != null) rider.teleportAsync(back, PlayerTeleportEvent.TeleportCause.PLUGIN);
            rider.sendMessage(Component.text(why, NamedTextColor.GOLD));
            rider.clearTitle();
        }
        if (refund && paid) module.refund(rider);
        if (model != null) model.fade(8);
        go(Phase.ENDING);
    }

    /** Ends without moving the rider (they were taken elsewhere). */
    private void endQuietly() {
        if (model != null) model.fade(8);
        go(Phase.ENDING);
    }

    /** Removes everything this ride holds. Safe to call twice. */
    void finish() {
        if (returnTicket != null) dk.ondskabensherre.eventyr.util.ReturnTickets.get().release(returnTicket);
        if (model != null) model.remove();
        for (long k : tickets) module.unticket(land.getWorld(), (int) (k >> 32), (int) k);
        tickets.clear();
    }

    boolean inChunk(World w, int cx, int cz) {
        return model != null && model.inChunk(w, cx, cz);
    }

    // ------------------------------------------------------------------ effects

    private Location here() {
        return model.seatLocation();
    }

    private void sound(Location at, Sound s, float vol, float pitch) {
        at.getWorld().playSound(at, s, SoundCategory.NEUTRAL, vol, pitch);
    }

    /** The train whistle: a horn over two flute notes a third apart, and a hiss of steam. */
    private void whistle(Location at, float vol) {
        World w = at.getWorld();
        w.playSound(at, Sound.ITEM_GOAT_HORN_SOUND_5, SoundCategory.NEUTRAL, vol * 0.9f, 1.35f);
        w.playSound(at, Sound.BLOCK_NOTE_BLOCK_FLUTE, SoundCategory.NEUTRAL, vol, 1.0f);
        w.playSound(at, Sound.BLOCK_NOTE_BLOCK_FLUTE, SoundCategory.NEUTRAL, vol, 1.26f);
        w.playSound(at, Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.NEUTRAL, vol * 0.4f, 1.3f);
    }

    /** A rising stream of light from the platform into the seat. */
    private void beam(Location from, Location to) {
        Vector d = to.toVector().subtract(from.toVector());
        int n = (int) Math.min(40, Math.max(6, d.length() * 3));
        for (int i = 0; i <= n; i++) {
            Location p = from.clone().add(d.clone().multiply(i / (double) n));
            from.getWorld().spawnParticle(Particle.END_ROD, p, 1, 0.08, 0.08, 0.08, 0.01, null, true);
        }
        from.getWorld().spawnParticle(Particle.DUST, from, 16, 0.4, 0.6, 0.4, 0,
                new Particle.DustOptions(Color.fromRGB(GLOW), 1.5f), true);
    }

    /** Action bar while seated: where the train is going and how far it still is. */
    private void hud() {
        if (t % 10 != 0 || !aboard) return;
        double left;
        if (warped) {
            Location seat = model.seatLocation();
            left = Math.hypot(seat.getX() - land.getX(), seat.getZ() - land.getZ());
        } else {
            left = Math.hypot(station.sx() - land.getX(), station.sz() - land.getZ());
        }
        int alt = (int) model.seatLocation().getY();
        rider.sendActionBar(Component.text("Sky Rail  ", TextColor.color(GLOW))
                .append(Component.text("to " + land.getBlockX() + ", " + land.getBlockZ(), NamedTextColor.WHITE))
                .append(Component.text("  ·  " + (int) left + " blocks  ·  height " + alt + "  ·  sneak to get off", NamedTextColor.GRAY)));
    }

    /** Speed lines and clouds rushing past the rider only (their own screen, so others are not flooded). */
    private void streaks(double speed, boolean clouds) {
        Location eye = rider.getEyeLocation();
        Vector f = path.dir(s);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int n = (int) Math.min(8, 2 + speed * 2);
        for (int i = 0; i < n; i++) {
            Vector side = perp(f, r.nextDouble() * Math.PI * 2).multiply(2 + r.nextDouble() * 5);
            Location p = eye.clone().add(f.clone().multiply(10 + r.nextDouble() * 6)).add(side);
            Vector vel = f.clone().multiply(-1);
            rider.spawnParticle(i % 3 == 0 ? Particle.CLOUD : Particle.END_ROD, p, 0, vel.getX(), vel.getY(), vel.getZ(), speed);
        }
        if (clouds && t % 5 == 0) {
            Vector side = perp(f, r.nextDouble() * Math.PI * 2).multiply(5 + r.nextDouble() * 6);
            Location p = eye.clone().add(f.clone().multiply(22)).add(side);
            for (int i = 0; i < 6; i++) {
                Location q = p.clone().add(r.nextGaussian() * 1.4, r.nextGaussian() * 0.5, r.nextGaussian() * 1.4);
                Vector vel = f.clone().multiply(-1);
                rider.spawnParticle(Particle.CLOUD, q, 0, vel.getX(), vel.getY(), vel.getZ(), speed * 0.9);
            }
        }
    }

    /** A unit vector perpendicular to {@code f} at angle {@code a} around it. */
    private static Vector perp(Vector f, double a) {
        Vector up = Math.abs(f.getY()) > 0.95 ? new Vector(1, 0, 0) : new Vector(0, 1, 0);
        Vector x = f.clone().crossProduct(up).normalize();
        Vector y = x.clone().crossProduct(f).normalize();
        return x.multiply(Math.cos(a)).add(y.multiply(Math.sin(a)));
    }
}
