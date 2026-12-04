package dk.ondskabensherre.eventyr.fishing;

import org.bukkit.Location;
import org.bukkit.entity.FishHook;
import org.bukkit.inventory.EquipmentSlot;

import java.util.Random;
import java.util.UUID;

/**
 * One player's fishing attempt from cast to catch. Phases: CAST (line in the water), SHAKE (set the hook by clicking
 * the SHAKE button), REEL (the track minigame), DONE. Physics run once per tick; the screen is redrawn every few ticks.
 */
final class Session {
    enum Phase { CAST, SHAKE, REEL, DONE }

    final UUID player;
    final FishHook hook;
    final EquipmentSlot hand;
    final Angler.Stats stats;
    final Random random = new Random();
    Phase phase = Phase.CAST;
    CatchRoll.Catch fish;
    int age;

    // custom media (lava / void): the hook is held in place and a bite timer runs here
    String medium = "water";
    Location anchor;
    int biteIn = -1;

    // shake
    int shakesLeft, shakesTotal, shakeTicks, shakeWindow, shakeCx, shakeRow = -1;

    // reel
    double zone, zoneVel, zoneW, fishPos = 0.5, fishVel, target = 0.5, progress;
    int retarget, burst, surge, dir, lastClickTick = -10, frame;
    boolean heavy, wasInside = true;
    double tension = 0.5;
    boolean tensionFight, snapped, slack, thrashing, giant;
    int fightTicks, thrashTicks, nextThrash = 65;
    /** TASK69 fairness: ticks spent at full tension / at zero tension; the line only snaps after {@link #grace()} ticks. */
    int redline, slackTicks;
    /** Ticks of warning before the next thrash ("it is about to run"); > 0 while the warning shows. */
    int warn;
    /** Giant fights: next progress checkpoint that forces a surge (0.35, then 0.7); 2 = done. Set {@link #surged} for the show. */
    int stage;
    boolean surged;
    /** Tension thresholds of the safe window where the reel makes progress. */
    static final double SAFE_LO = 0.15, SAFE_HI = 0.85;
    static final int WARN_TICKS = 18, SLACK_GRACE = 40;

    /** Set while the screen is being re-opened, so the close event of the old view is not an ESC. */
    boolean reopening;
    /** Reel input this tick: right-click (or sneak / jump) held. */
    boolean held;

    Session(UUID player, FishHook hook, EquipmentSlot hand, Angler.Stats stats) {
        this.player = player;
        this.hook = hook;
        this.hand = hand;
        this.stats = stats;
    }

    boolean playing() {
        return phase == Phase.SHAKE || phase == Phase.REEL;
    }

    // ------------------------------------------------------------------ reel physics

    void startReel(FishingData.Track t) {
        phase = Phase.REEL;
        double d = fish.difficulty();
        // x1.5 since the hold-to-reel bar (owner, 2026-11-02: too hard)
        zoneW = Math.min(0.75, 1.5 * Math.max(Math.max(0.08, stats.control * 0.6), Math.min(0.6, stats.control * (1 - 0.025 * (d - 1)))));
        zone = Math.max(0, 0.5 - zoneW / 2);
        progress = t.start_progress;
        fishPos = 0.5;
        target = 0.5;
        giant = fish.species() != null && fish.species().giant();
        // giants are judged against a rod's line, not its scale: a whale is "too heavy" only past 6x the rod's limit
        heavy = fish.species() != null && fish.kg() > stats.maxWeight * (giant ? 6 : 1);
        tensionFight = fish.species() != null && (shark() || giant || fish.kg() >= 40);
        if (giant) nextThrash = 90;
    }

    /** One left-click: an impulse to the right (at most one per tick). */
    void click(FishingData.Track t) {
        if (lastClickTick == age) return;
        lastClickTick = age;
        zoneVel = Math.min(t.max_speed, Math.max(zoneVel, -0.01) + t.impulse);
    }

    /** Advances one tick; returns +1 when caught, -1 when it escaped, 0 otherwise. */
    int tickReel(FishingData.Track t) {
        double d = fish.difficulty();
        if (stats.has("auto_reel")) held = fishPos > zone + zoneW / 2 + zoneVel * 5;
        if (tensionFight && stats.has("auto_reel")) {
            if (tension > .76 || thrashing || warn > 0) held = false;
            else if (tension < .24) held = true;
        }
        // catch zone: holding pushes right, letting go lets gravity pull it left
        double acc = held ? t.lift : -t.gravity;
        // turning around brakes hard, so the zone stops where you let go instead of sliding past the fish
        if (held ? zoneVel < 0 : zoneVel > 0) acc *= t.brake;
        zoneVel = Math.max(-t.max_speed, Math.min(t.max_speed, zoneVel + acc));
        if (stats.has("steady")) zoneVel *= t.steady_momentum;
        zone += zoneVel;
        if (zone < 0) { zone = 0; zoneVel = 0; }
        if (zone > 1 - zoneW) { zone = 1 - zoneW; zoneVel = -zoneVel * t.bounce; }
        // fish
        moveFish(d);
        if (tensionFight) {
            fightTicks++;
            boolean runs = shark() || giant;
            if (runs && warn == 0 && --nextThrash <= 0) warn = WARN_TICKS;   // telegraph first, then thrash
            if (warn > 0 && --warn == 0) {
                thrashTicks = giant ? 22 + random.nextInt(12) : 15 + random.nextInt(12);
                nextThrash = giant ? 80 + random.nextInt(60) : 65 + random.nextInt(65);
            }
            thrashing = thrashTicks > 0;
            if (thrashing) thrashTicks--;
            if (giant && stage < 2 && progress >= (stage == 0 ? 0.35 : 0.7)) {
                stage++;
                surged = true;
                if (warn == 0 && !thrashing) warn = WARN_TICKS / 2;
            }
            tension += tensionStep();
            if (tension >= 1) {
                tension = 1;
                if (++redline > grace()) { snapped = true; return -1; }
            } else if (tension < 0.95) redline = Math.max(0, redline - 2);
            if (tension <= 0) {
                tension = 0;
                if (++slackTicks > SLACK_GRACE) { slack = true; return -1; }
            } else slackTicks = Math.max(0, slackTicks - 2);
        }
        // progress
        boolean inside = fishPos >= zone && fishPos <= zone + zoneW;
        if (inside && (!tensionFight || tension >= SAFE_LO && tension <= SAFE_HI)) progress += t.gain / (1 + 0.04 * d) * (heavy ? t.overweight_gain : 1);
        else progress -= t.drain * (1 + 0.12 * d) * (1 - stats.resilience) * (heavy ? t.overweight_drain : 1);
        wasInside = inside;
        if (progress >= 1) return 1;
        if (progress <= 0) return -1;
        return 0;
    }

    private void moveFish(double d) {
        Random r = random;
        double spd = 0.006 + 0.0022 * d;
        double accel = 0.08;
        if ((shark() || giant) && thrashing) {
            target = (fightTicks / 6) % 2 == 0 ? 0.95 : 0.05;
            spd *= 1.6;
            accel = 0.3;
        }
        switch (fish.behaviour()) {
            case "erratic" -> {
                if (--retarget <= 0) { target = r.nextDouble(); retarget = interval(24, d); }
                if (burst <= 0 && r.nextDouble() < 0.004 * d) {
                    target = fishPos < 0.5 ? 0.7 + 0.3 * r.nextDouble() : 0.3 * r.nextDouble();
                    burst = 8 + (int) d;
                }
                if (burst > 0) { burst--; spd *= 1.8; accel = 0.25; }
            }
            case "sinker" -> {
                if (--retarget <= 0) {
                    target = r.nextDouble() < 0.2 ? 0.5 + 0.5 * r.nextDouble() : Math.pow(r.nextDouble(), 2) * 0.7;
                    retarget = interval(40, d);
                }
                spd *= 0.75;
            }
            case "jumper" -> {
                if (--retarget <= 0) {
                    target = fishPos < 0.5 ? 0.6 + 0.4 * r.nextDouble() : 0.4 * r.nextDouble();
                    retarget = interval(46, d);
                    burst = 10;
                }
                if (burst > 0) { burst--; spd *= 2.0; accel = 0.3; } else spd *= 0.25;
            }
            case "abyssal" -> {
                if (surge > 0) {
                    surge--;
                    if (--retarget <= 0) { target = fishPos < 0.5 ? 0.75 + 0.25 * r.nextDouble() : 0.25 * r.nextDouble(); retarget = 5 + r.nextInt(5); }
                    spd *= 1.9;
                    accel = 0.3;
                } else {
                    if (--retarget <= 0) { target = Math.max(0, Math.min(1, fishPos + (r.nextDouble() - 0.5) * 0.5)); retarget = interval(40, d); }
                    if (r.nextDouble() < 0.0025 * d) { surge = 18 + 2 * (int) d; retarget = 0; }
                    spd *= 0.6;
                }
            }
            case "steady" -> {
                target = 0.5 + 0.32 * Math.sin(age / 30.0);
                spd *= 0.5;
            }
            default -> { // calm
                if (--retarget <= 0) { target = Math.max(0, Math.min(1, fishPos + (r.nextDouble() - 0.5) * 0.7)); retarget = interval(50, d); }
                spd *= 0.6;
            }
        }
        if ((shark() || giant) && thrashing) target = (fightTicks / (giant ? 9 : 6)) % 2 == 0 ? 0.95 : 0.05;
        double desired = Math.max(-spd, Math.min(spd, (target - fishPos) * 0.3));
        fishVel += (desired - fishVel) * Math.min(1, accel * 4);
        fishPos += fishVel;
        if (fishPos < 0) { fishPos = 0; fishVel = Math.abs(fishVel) * 0.5; }
        if (fishPos > 1) { fishPos = 1; fishVel = -Math.abs(fishVel) * 0.5; }
        dir = Math.abs(fishVel) < 0.0015 ? 0 : fishVel > 0 ? 1 : -1;
    }

    private int interval(int base, double d) {
        return Math.max(4, (int) (base / (1 + 0.25 * d) * (0.6 + 0.8 * random.nextDouble())));
    }

    /**
     * Tension change this tick. Holding pulls it up (much harder during a thrash, a bit harder when overweight), letting go
     * lets it fall. The rod's line strength scales every rise: Brinecrown builds tension at 40% of a bare rod's rate.
     */
    double tensionStep() {
        double rise = 1 - stats.line;
        if (!held) return thrashing ? -0.003 : -0.0055;
        double up = 0.0055 + (thrashing ? 0.010 : 0);
        if (heavy) up += 0.003 * Math.min(2, fish.kg() / Math.max(1, stats.maxWeight * (giant ? 6 : 1)));
        return up * rise;
    }

    /** Ticks the line survives at full tension before it snaps: 10 (bare rod) .. 26 (Brinecrown). */
    int grace() {
        return 10 + (int) Math.round(25 * stats.line);
    }

    boolean shark() {
        return fish != null && fish.species() != null && (fish.species().id.contains("shark") || fish.species().tags.contains("shark"));
    }

    // ------------------------------------------------------------------ shake

    void startShake(FishingData.Shake s) {
        phase = Phase.SHAKE;
        double d = fish.difficulty();
        shakesTotal = shakesLeft = Math.max(2, Math.min(5, 2 + (int) (d / 3)));
        shakeWindow = Math.max(s.min_window_ticks, s.window_ticks - (int) (2 * d));
        nextShake();
    }

    void nextShake() {
        int row, cx;
        do {
            row = random.nextInt(Hud.SHAKE_ROWS.length);
            cx = 16 + 18 * random.nextInt(9);
        } while (row == shakeRow && cx == shakeCx);
        shakeRow = row;
        shakeCx = cx;
        shakeTicks = 0;
    }

    /** True if a click on chest-screen slot {@code raw} lands on the SHAKE button. */
    boolean hitsShake(int raw) {
        int sx, sy;
        if (raw < 0 || raw > 89) return false;
        if (raw < 54) { sx = 16 + 18 * (raw % 9); sy = 26 + 18 * (raw / 9); }
        else if (raw < 81) { sx = 16 + 18 * ((raw - 54) % 9); sy = 148 + 18 * ((raw - 54) / 9); }
        else { sx = 16 + 18 * (raw - 81); sy = 206; }
        int dx = Math.abs(sx - shakeCx), dy = Math.abs(sy - Hud.SHAKE_ROWS[shakeRow]);
        return (dx == 0 && dy <= 18) || (dy == 0 && dx <= 18);
    }
}
