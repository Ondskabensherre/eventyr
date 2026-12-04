package dk.ondskabensherre.eventyr.vehicle;

import com.google.gson.JsonObject;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * One Small Airship: a balloon envelope over a wooden gondola with two propellers, a rudder and a pennant, built from
 * six item displays, four invisible seat displays (pilot + three passengers) and two interaction hitboxes (12
 * entities). Position, heading and fuel are plain data saved by {@link Airships}; the entities are never saved with
 * chunks and only exist while the ship's chunk is loaded. A ship only runs a timer while someone is aboard (and a
 * moment after, while it coasts to a stop); empty ships are parked and cost nothing.
 * <p>
 * The pilot uses the 26.3 input API ({@link Player#getCurrentInput()}): W/S move the throttle lever (it stays where
 * it is put), A/D turn, jump climbs (burner), sneak sinks. Speed is capped well under what chunk loading keeps up
 * with, and the ship slows to a crawl if the land ahead is not loaded yet.
 */
final class Airship {

    static final String ITEM = "small_airship";
    /** Top speed in blocks per tick (7.6 blocks per second, about a trotting horse). */
    static final double MAX_SPEED = 0.38;
    /** Fuel tank size; 1 unit = one tick at full throttle. */
    static final double TANK = 36000;

    private record Part(String model, float x, float y, float z, float scale, float view) {}

    /** Model parts in ship space (+Z = bow, +X = port, y = up from the gondola floor), metres. */
    private static final Part[] PARTS = {
            new Part("veh_airship_envelope", 0f, 3.6f, 0f, 2.4f, 2.5f),
            new Part("veh_airship_gondola", 0f, 0.75f, 0f, 1.5f, 2.0f),
            new Part("veh_airship_propeller", 1.45f, 0.8f, -1.95f, 1.1f, 1.2f),
            new Part("veh_airship_propeller", -1.45f, 0.8f, -1.95f, 1.1f, 1.2f),
            new Part("veh_airship_rudder", 0f, 3.6f, -3.45f, 1.6f, 1.5f),
            new Part("veh_airship_flag", 0f, 5.0f, 2.2f, 1.0f, 1.5f),          // on top of the envelope, near the nose
    };
    private static final int PROP_L = 2, PROP_R = 3, RUDDER = 4, FLAG = 5;
    /**
     * The model displays stand this far above the gondola floor (and shift their parts down by as much): a display
     * takes its light from the block it stands in, and a landed ship's floor point sits just inside the ground.
     */
    private static final float LIFT = 0.5f;
    /** Seat points: 0 = pilot at the helm by the engine, 1-3 passengers. */
    static final double[][] SEATS = {{0, 0.62, -0.95}, {0.5, 0.62, 0.3}, {-0.5, 0.62, 0.3}, {0, 0.62, 1.3}};
    private static final double[] EXHAUST = {0, 1.75, -1.85};
    private static final double[] BURNER = {0, 2.1, 0};
    /** Collision sample points in ship space: x, y, z, 1 = bottom point (water counts as ground). */
    private static final double[][] HULL = hull();

    final UUID id;
    UUID owner;
    String ownerName;
    UUID worldId;
    double x, y, z;
    float yaw;
    double fuel;

    // runtime (rebuilt whenever the ship is spawned)
    private final ItemDisplay[] parts = new ItemDisplay[PARTS.length];
    private final ItemDisplay[] seats = new ItemDisplay[SEATS.length];
    private Interaction hullBox, balloonBox;
    boolean spawned;
    boolean active;
    boolean dirty;
    boolean landed;
    private double speed, vy, turn, throttle, propSpeed, propAngle;
    private boolean holdBack;
    private int age, pilotSneak, landedSneak, waitShown;

    Airship(UUID id) {
        this.id = id;
    }

    World world() {
        return Bukkit.getWorld(worldId);
    }

    Location center() {
        World w = world();
        return w == null ? null : new Location(w, x, y, z, yaw, 0);
    }

    // ------------------------------------------------------------------ entities

    /** Spawns the model. unfold = the placing animation (parts grow out of the crate). */
    void spawn(boolean unfold) {
        World w = world();
        if (spawned || w == null || !w.isChunkLoaded((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4)) return;
        String tag = id.toString();
        Location at = new Location(w, x, y, z, yaw, 0);
        Location lifted = new Location(w, x, y + LIFT, z, yaw, 0);
        for (int i = 0; i < PARTS.length; i++) {
            Part pt = PARTS[i];
            ItemDisplay d = VFx.itemDisplay(lifted, pt.model, tag);
            d.setTeleportDuration(2);
            d.setViewRange(pt.view);
            d.setInterpolationDuration(unfold ? 0 : 2);
            d.setTransformation(transform(i, unfold ? 0.05f : 1f));
            parts[i] = d;
        }
        for (int i = 0; i < SEATS.length; i++) {
            ItemDisplay s = VFx.itemDisplay(seat(w, i, 0), null, tag);
            s.setTeleportDuration(2);
            seats[i] = s;
        }
        hullBox = box(w, at, 2.6f, 1.3f, tag);
        balloonBox = box(w, at.clone().add(0, 2.1, 0), 3.4f, 3.0f, tag);
        spawned = true;
        if (unfold) {
            VFx.later(1, () -> {
                for (int i = 0; i < parts.length; i++) setTransform(i, 1f, 10 + i * 2);
            });
        }
    }

    private static Interaction box(World w, Location at, float width, float height, String tag) {
        Location l = at.clone();
        l.setYaw(0);
        return VFx.temp(w.spawn(l, Interaction.class, e -> {
            e.setPersistent(false);
            e.setInteractionWidth(width);
            e.setInteractionHeight(height);
            e.setResponsive(true);
        }), tag);
    }

    /** Removes the model; riders still aboard get a slow fall if the ship is in the air. */
    void despawn() {
        Airships.removing = true;
        try {
            for (Player p : riders()) {
                p.leaveVehicle();
                if (!landed) Airships.softFall(p);
            }
            for (int i = 0; i < parts.length; i++) { VFx.kill(parts[i]); parts[i] = null; }
            for (int i = 0; i < seats.length; i++) { VFx.kill(seats[i]); seats[i] = null; }
            VFx.kill(hullBox);
            VFx.kill(balloonBox);
            hullBox = balloonBox = null;
        } finally {
            Airships.removing = false;
        }
        spawned = false;
    }

    /** True if every entity of a spawned ship is still there (a chunk unload drops them). */
    boolean intact() {
        if (!spawned) return false;
        for (ItemDisplay d : parts) if (d == null || !d.isValid()) return false;
        for (ItemDisplay d : seats) if (d == null || !d.isValid()) return false;
        return hullBox != null && hullBox.isValid() && balloonBox != null && balloonBox.isValid();
    }

    boolean owns(Entity e) {
        return id.toString().equals(VFx.tagOf(e));
    }

    int seatOf(Entity e) {
        for (int i = 0; i < seats.length; i++) if (seats[i] != null && seats[i].equals(e)) return i;
        return -1;
    }

    Player rider(int seat) {
        ItemDisplay s = seats[seat];
        if (s == null || !s.isValid()) return null;
        for (Entity e : s.getPassengers()) if (e instanceof Player p) return p;
        return null;
    }

    List<Player> riders() {
        List<Player> out = new ArrayList<>();
        for (int i = 0; i < seats.length; i++) {
            Player p = rider(i);
            if (p != null) out.add(p);
        }
        return out;
    }

    /** The seat this player sits in, or -1. */
    int seatOfRider(Player p) {
        for (int i = 0; i < seats.length; i++) if (p.equals(rider(i))) return i;
        return -1;
    }

    /** Seats the player; pilot = true asks for the helm. Returns the seat, or -1 if none was free. */
    int seatPlayer(Player p, boolean pilot) {
        int[] order = pilot ? new int[]{0} : new int[]{1, 2, 3};
        for (int i : order) {
            if (seats[i] == null || !seats[i].isValid() || rider(i) != null) continue;
            int old = seatOfRider(p);
            if (old >= 0) {
                Airships.removing = true;
                try { p.leaveVehicle(); } finally { Airships.removing = false; }
            }
            if (seats[i].addPassenger(p)) {
                start();
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ placing the model

    private Location seat(World w, int i, double bob) {
        double[] s = SEATS[i];
        return local(w, s[0], s[1] + bob, s[2]);
    }

    /** Ship space to world space at the current position and heading. */
    private Location local(World w, double lx, double ly, double lz) {
        double r = Math.toRadians(yaw), c = Math.cos(r), s = Math.sin(r);
        return new Location(w, x + lx * c - lz * s, y + ly, z + lx * s + lz * c, yaw, 0);
    }

    private void place(double bob) {
        World w = world();
        Location at = new Location(w, x, y + bob + LIFT, z, yaw, 0);
        for (ItemDisplay d : parts) if (d != null && d.isValid()) d.teleport(at);
        for (int i = 0; i < seats.length; i++) {
            ItemDisplay s = seats[i];
            if (s == null || !s.isValid()) continue;
            Location l = seat(w, i, bob);
            if (s.getPassengers().isEmpty()) s.teleport(l);
            else s.teleport(l, TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }
        Location flat = at.clone();
        flat.setYaw(0);
        if (hullBox != null && hullBox.isValid()) hullBox.teleport(flat);
        if (balloonBox != null && balloonBox.isValid()) balloonBox.teleport(flat.clone().add(0, 2.1, 0));
    }

    private Transformation transform(int i, float grow) {
        Part pt = PARTS[i];
        Quaternionf q = new Quaternionf();
        if (i == PROP_L) q.rotationZ((float) Math.toRadians(propAngle));
        else if (i == PROP_R) q.rotationZ((float) Math.toRadians(-propAngle));
        else if (i == RUDDER) q.rotationY((float) Math.toRadians(VFx.clamp(-turn * 11, -30, 30)));
        else if (i == FLAG) {
            double amp = 9 + 22 * Math.abs(speed) / MAX_SPEED;
            q.rotationY((float) Math.toRadians(Math.sin(age * 0.33 + x * 0.1) * amp));
        }
        return new Transformation(new Vector3f(pt.x, pt.y - LIFT, pt.z).mul(grow), q, new Vector3f(pt.scale * grow), VFx.flip());
    }

    private void setTransform(int i, float grow, int ticks) {
        ItemDisplay d = parts[i];
        if (d == null || !d.isValid()) return;
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(transform(i, grow));
    }

    /** The pennant flutters slowly while the ship is parked and someone is near (called by the keeper). */
    void idleFlutter() {
        age += 40;
        setTransform(FLAG, 1f, 40);
    }

    // ------------------------------------------------------------------ flying

    /** Starts the flight timer if it is not running. */
    void start() {
        if (active || !spawned) return;
        active = true;
        VFx.loop(1, 1, i -> tick(), () -> {
            active = false;
            Airships.save();
        });
    }

    private boolean tick() {
        World w = world();
        if (w == null || !spawned) return false;
        if (!intact()) {
            Airships.respawn(this);
            return false;
        }
        age++;
        Player pilot = rider(0);
        // the pilot's sneak means "sink": holding it on the ground (or for 2.5 s in the air) steps off
        if (pilot != null && pilot.getCurrentInput().isSneak()) {
            pilotSneak++;
            landedSneak = landed ? landedSneak + 1 : 0;
            if (landedSneak >= 8 || pilotSneak >= 50) {
                stepOff(pilot);
                pilot = null;
            }
        } else {
            pilotSneak = 0;
            landedSneak = 0;
        }
        List<Player> riders = riders();
        boolean sinking = !landed && y > w.getMinHeight() + 2;   // an empty ship in the air keeps ticking until it is down
        if (riders.isEmpty() && !sinking && Math.abs(speed) < 0.004 && Math.abs(vy) < 0.004 && Math.abs(turn) < 0.05 && age > 2) {
            speed = vy = turn = throttle = 0;
            propSpeed = 0;
            setTransform(PROP_L, 1f, 6);
            setTransform(PROP_R, 1f, 6);
            setTransform(RUDDER, 1f, 6);
            place(0);
            return false;                                   // parked
        }
        Input in = pilot != null ? pilot.getCurrentInput() : null;
        boolean fuelled = fuel > 0;
        boolean running = fuelled && pilot != null;          // the engine only runs with someone at the helm

        // throttle lever: W/S move it and it stays put; S stops at zero before it goes into reverse
        if (in != null && fuelled) {
            if (in.isForward() && !in.isBackward()) throttle = Math.min(1, throttle + 0.02);
            else if (in.isBackward() && !in.isForward()) {
                if (throttle > 0) {
                    throttle = Math.max(0, throttle - 0.035);
                    if (throttle == 0) holdBack = true;
                } else if (!holdBack) throttle = Math.max(-0.4, throttle - 0.02);
            }
            if (!in.isBackward()) holdBack = false;
        }
        if (pilot == null || !fuelled) throttle = approach(throttle, 0, 0.03);

        // speed, capped while the land ahead is still loading
        String note = null;
        double cap = MAX_SPEED;
        double dirSign = Math.abs(speed) > 0.01 ? Math.signum(speed) : Math.signum(throttle);
        if (dirSign != 0 && !aheadLoaded(w, dirSign)) {
            cap = 0.05;
            note = "Waiting for the land ahead to load...";
        }
        double target = VFx.clamp(throttle * MAX_SPEED, -cap, cap);
        speed += VFx.clamp(target - speed, -0.009, landed ? 0.004 : 0.006);
        if (landed && Math.abs(throttle) < 0.05) speed *= 0.85;

        // turning (slower on the ground)
        double turnTarget = 0;
        if (in != null) {
            double rate = 1.0 + 1.6 * Math.abs(speed) / MAX_SPEED;
            if (in.isLeft() && !in.isRight()) turnTarget = -rate;
            else if (in.isRight() && !in.isLeft()) turnTarget = rate;
            if (landed) turnTarget *= 0.4;
        }
        turn += VFx.clamp(turnTarget - turn, -0.18, 0.18);

        // climb with the burner, sink with sneak; without a pilot the balloon slowly lets the ship down (passengers who
        // may not take the helm are never stuck in the sky)
        boolean climbing = false;
        double vyTarget = 0;
        if (pilot != null) {
            if (!fuelled) vyTarget = landed ? 0 : -0.035;
            else if (in != null && in.isJump() && !in.isSneak()) {
                vyTarget = y < ceiling(w) ? 0.14 : 0;
                climbing = vyTarget > 0;
            } else if (in != null && in.isSneak() && !in.isJump()) vyTarget = -0.16;
        } else if (!landed) vyTarget = -0.04;
        vy += VFx.clamp(vyTarget - vy, -0.012, 0.012);

        // move: turn, then across, then up/down, each checked against blocks
        if (Math.abs(turn) > 1e-3) {
            float ny = (float) VFx.wrap(yaw + turn);
            if (!collides(w, x, y, z, ny)) yaw = ny;
            else turn = 0;
        }
        if (Math.abs(speed) > 1e-4) {
            double r = Math.toRadians(yaw);
            double dx = -Math.sin(r) * speed, dz = Math.cos(r) * speed;
            Location probe = new Location(w, x + dx + Math.signum(dx) * 4.5, y, z + dz + Math.signum(dz) * 4.5);
            if (!w.getWorldBorder().isInside(probe)) {
                speed = 0;
                throttle = 0;
                note = "The world border stops the airship";
            } else if (!collides(w, x + dx, y, z + dz, yaw)) {
                x += dx;
                z += dz;
            } else {
                bump(w);
            }
        }
        if (Math.abs(vy) > 1e-4) {
            if (!collides(w, x, y + vy, z, yaw)) {
                y += vy;
                if (vy > 0) landed = false;
            } else {
                if (vy < 0) {                                // settle right onto the ground instead of hovering above it
                    double snap = Math.floor(y + vy + 0.02) + 1 - 0.019;
                    if (snap < y && !collides(w, x, snap, z, yaw)) y = snap;
                    if (vy < -0.06) touchdown(w);
                    landed = true;
                }
                vy = 0;
            }
        }
        if (age % 10 == 0) landed = collides(w, x, y - 0.1, z, yaw);

        // fuel
        if (running) {
            fuel -= 0.12 + 0.88 * Math.abs(throttle) + (climbing ? 0.45 : 0);
            if (fuel <= 0) {
                fuel = 0;
                outOfFuel(w);
            }
        }

        double bob = landed || riders.isEmpty() ? 0 : Math.sin(age / 14.0) * 0.05;
        place(bob);
        animate(w, running, climbing);
        if (pilot != null && age % 5 == 0) hud(pilot, note);
        else if (note != null && pilot != null && waitShown++ % 20 == 0) VFx.bar(pilot, note, 0xFFC86A);
        dirty = true;
        return true;
    }

    private static double approach(double v, double target, double step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }

    private static double ceiling(World w) {
        return w.getMaxHeight() - 6.5;
    }

    /** Both chunks 12 and 12 + 60 ticks of travel ahead must be loaded before the ship goes faster than a crawl. */
    private boolean aheadLoaded(World w, double sign) {
        double r = Math.toRadians(yaw);
        double fx = -Math.sin(r) * sign, fz = Math.cos(r) * sign;
        for (double d : new double[]{12, 12 + MAX_SPEED * 60}) {
            int cx = (int) Math.floor(x + fx * d) >> 4, cz = (int) Math.floor(z + fz * d) >> 4;
            if (!w.isChunkLoaded(cx, cz)) return false;
        }
        return true;
    }

    private void bump(World w) {
        if (Math.abs(speed) > 0.1) {
            Location c = local(w, 0, 1, 0);
            VFx.sound(c, Sound.BLOCK_WOOD_PLACE, 1f, 0.6f);
            VFx.sound(c, Sound.BLOCK_WOOL_STEP, 1f, 0.7f);
            w.spawnParticle(Particle.CLOUD, c, 6, 1.2, 0.6, 1.2, 0.02);
        }
        speed = -speed * 0.2;
    }

    private void touchdown(World w) {
        Location c = local(w, 0, 0.1, 0);
        VFx.sound(c, Sound.BLOCK_WOOD_PLACE, 1f, 0.7f);
        VFx.sound(c, Sound.BLOCK_WOOL_STEP, 0.8f, 0.6f);
        w.spawnParticle(Particle.CLOUD, c, 10, 1.2, 0.05, 1.8, 0.03);
    }

    private void outOfFuel(World w) {
        Location c = local(w, EXHAUST[0], EXHAUST[1], EXHAUST[2]);
        VFx.sound(c, Sound.BLOCK_FIRE_EXTINGUISH, 0.9f, 0.7f);
        VFx.sound(c, Sound.BLOCK_PISTON_CONTRACT, 0.6f, 0.5f);
        w.spawnParticle(Particle.LARGE_SMOKE, c, 12, 0.2, 0.3, 0.2, 0.03);
        for (Player p : riders()) {
            VFx.tell(p, "The airship is out of fuel and sinks slowly. Right-click it with coal, charcoal or blaze powder.",
                    0xFF8A5A);
        }
    }

    private void animate(World w, boolean running, boolean climbing) {
        double thr = Math.abs(throttle);
        double want = running ? (14 + 70 * thr) * (throttle < -0.02 ? -1 : 1) : 0;
        propSpeed = approach(propSpeed, want, 4);
        if (age % 2 == 0) {
            propAngle = (propAngle + propSpeed * 2) % 360;
            setTransform(PROP_L, 1f, 2);
            setTransform(PROP_R, 1f, 2);
        }
        if (age % 3 == 0) setTransform(RUDDER, 1f, 3);
        if (age % 4 == 0) setTransform(FLAG, 1f, 4);

        if (running) {
            Location ex = local(w, EXHAUST[0], EXHAUST[1], EXHAUST[2]);
            if (age % 2 == 0) w.spawnParticle(Particle.SMOKE, ex, 1 + (int) (thr * 2), 0.05, 0.05, 0.05, 0.02);
            if (thr > 0.6 && age % 4 == 0) w.spawnParticle(Particle.LARGE_SMOKE, ex, 1, 0.05, 0.05, 0.05, 0.02);
            if (age % 30 == 0) w.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, ex, 1, 0.05, 0.05, 0.05, 0.01);
            int every = (int) Math.round(11 - 7 * thr);
            if (age % every == 0) {
                VFx.sound(ex, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.45f, (float) (0.55 + 0.5 * thr));
                if (age % (every * 2) == 0) VFx.sound(ex, Sound.BLOCK_CHAIN_STEP, 0.22f, (float) (0.7 + 0.6 * thr));
            }
            if (thr > 0.15 && age % 5 == 0) {
                VFx.sound(local(w, 0, 0.8, -1.95), Sound.ENTITY_PHANTOM_FLAP, (float) (0.12 + 0.2 * thr), (float) (1.3 + 0.5 * thr));
            }
        }
        if (climbing) {
            Location b = local(w, BURNER[0], BURNER[1], BURNER[2]);
            if (age % 2 == 0) w.spawnParticle(Particle.FLAME, b, 2, 0.12, 0.05, 0.12, 0.02);
            if (age % 12 == 0) VFx.sound(b, Sound.ITEM_FIRECHARGE_USE, 0.35f, 0.6f);
        }
        if (age % 70 == 0) VFx.sound(local(w, 0, 1.6, 0), Sound.BLOCK_LADDER_STEP, 0.3f, 0.6f);   // rigging creaks
    }

    private void hud(Player p, String note) {
        TextComponent.Builder b = Component.text();
        b.append(Component.text("Throttle ", TextColor.color(0xC8C8C8)));
        int seg = 10;
        int full = (int) Math.round(Math.abs(throttle) * seg);
        boolean rev = throttle < -0.01;
        for (int i = 0; i < seg; i++) {
            int rgb = i >= full ? 0x3A3A3A : rev ? 0xFF8A5A : i < 6 ? 0x6BD66B : 0xFFC93A;
            b.append(Component.text("|", TextColor.color(rgb)));
        }
        b.append(Component.text(rev ? " back" : " " + Math.round(throttle * 100) + "%", TextColor.color(0xFFFFFF)));
        double pct = fuel / TANK * 100;
        b.append(Component.text("   Fuel " + (int) Math.ceil(pct) + "%", TextColor.color(pct < 10 ? 0xFF5A3A : 0xFFB347)));
        b.append(Component.text("   Height " + (int) Math.floor(y), TextColor.color(0x9FD8FF)));
        if (note != null) b.append(Component.text("   " + note, TextColor.color(0xFFC86A)));
        else if (fuel <= 0) b.append(Component.text("   out of fuel!", TextColor.color(0xFF5A3A)));
        else if (landed && Math.abs(throttle) < 0.05) b.append(Component.text("   landed", TextColor.color(0xC8C8C8)));
        dk.ondskabensherre.eventyr.util.ActionBar.hud(p, b.build());
    }

    /** The pilot wants off: allowed when landed, or after holding sneak for 2.5 seconds. */
    boolean pilotMayLeave() {
        return landed || pilotSneak >= 50;
    }

    boolean sneakHintDue() {
        return pilotSneak <= 1 || pilotSneak % 40 == 0;
    }

    private void stepOff(Player p) {
        Airships.removing = true;
        try {
            p.leaveVehicle();
        } finally {
            Airships.removing = false;
        }
        pilotSneak = landedSneak = 0;
        if (landed) VFx.bar(p, "You step off the airship", 0x9FD8FF);
        else {
            Airships.softFall(p);
            VFx.bar(p, "You jump off the airship", 0x9FD8FF);
        }
    }

    // ------------------------------------------------------------------ blocks

    private static double[][] hull() {
        List<double[]> pts = new ArrayList<>();
        for (double lx : new double[]{-0.95, 0, 0.95}) {
            for (double lz : new double[]{-1.95, -1, 0, 1, 1.95}) {
                pts.add(new double[]{lx, 0.02, lz, 1});
                pts.add(new double[]{lx, 1.05, lz, 0});
            }
        }
        for (double lz : new double[]{-3.3, -1.7, 0, 1.7, 3.3}) {
            double half = Math.abs(lz) > 3 ? 0.6 : Math.abs(lz) > 1.5 ? 1.2 : 1.4;
            for (double lx : new double[]{-half, 0, half}) {
                for (double ly : new double[]{2.3, 3.6, 4.9}) {
                    if (Math.abs(lz) > 3 && lx != 0 && ly != 3.6) continue;
                    pts.add(new double[]{lx, ly, lz, 0});
                }
            }
        }
        pts.add(new double[]{1.45, 0.8, -1.95, 0});
        pts.add(new double[]{-1.45, 0.8, -1.95, 0});
        pts.add(new double[]{0, 3.6, -3.65, 0});
        pts.add(new double[]{0, 6.2, 2.2, 0});         // pennant
        return pts.toArray(new double[0][]);
    }

    /** True if the ship would overlap a solid block (or an unloaded chunk) at this position and heading. */
    static boolean collides(World w, double cx, double cy, double cz, double yawDeg) {
        double r = Math.toRadians(yawDeg), c = Math.cos(r), s = Math.sin(r);
        int min = w.getMinHeight(), max = w.getMaxHeight();
        for (double[] p : HULL) {
            int bx = (int) Math.floor(cx + p[0] * c - p[2] * s);
            int by = (int) Math.floor(cy + p[1]);
            int bz = (int) Math.floor(cz + p[0] * s + p[2] * c);
            if (by < min) return true;
            if (by >= max) continue;
            if (!w.isChunkLoaded(bx >> 4, bz >> 4)) return true;
            Block b = w.getBlockAt(bx, by, bz);
            Material m = b.getType();
            if (m.isAir()) continue;
            if (p[3] > 0 && b.isLiquid()) return true;
            if (!b.isPassable()) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ save data

    JsonObject toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id.toString());
        o.addProperty("owner", owner.toString());
        o.addProperty("owner_name", ownerName);
        o.addProperty("world", worldId.toString());
        o.addProperty("x", Math.round(x * 1000) / 1000.0);
        o.addProperty("y", Math.round(y * 1000) / 1000.0);
        o.addProperty("z", Math.round(z * 1000) / 1000.0);
        o.addProperty("yaw", Math.round(yaw * 10) / 10.0);
        o.addProperty("fuel", Math.round(fuel));
        return o;
    }

    static Airship fromJson(JsonObject o) {
        Airship a = new Airship(UUID.fromString(o.get("id").getAsString()));
        a.owner = UUID.fromString(o.get("owner").getAsString());
        a.ownerName = o.has("owner_name") ? o.get("owner_name").getAsString() : "?";
        a.worldId = UUID.fromString(o.get("world").getAsString());
        a.x = o.get("x").getAsDouble();
        a.y = o.get("y").getAsDouble();
        a.z = o.get("z").getAsDouble();
        a.yaw = o.get("yaw").getAsFloat();
        a.fuel = o.has("fuel") ? o.get("fuel").getAsDouble() : 0;
        return a;
    }
}
