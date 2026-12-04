package dk.ondskabensherre.eventyr.vehicle;

/** Deterministic 20 Hz flight instruments. Speeds are blocks/tick; no world or entity side effects. */
final class JetPhysics {
    static final double CRUISE = 1.35, MAX = 2.25, STALL = .36;
    double throttle, rpm, speed, heat;
    float yaw, pitch, bank, turn;
    boolean boost, overheated;
    int age, rollTick = -1, rollDirection, lastLeft = -100, lastRight = -100, rollReady;
    private boolean leftHeld, rightHeld;

    void step(boolean piloted, boolean fuel, boolean forward, boolean backward, boolean sprint,
              boolean left, boolean right, float lookYaw, float lookPitch, boolean ground) {
        age++;
        if (piloted) throttle = Math.clamp(throttle + (forward ? .012 : 0) - (backward ? .022 : 0), 0, 1);
        else throttle = Math.max(0, throttle - .025);
        double targetRpm = piloted && fuel ? .16 + throttle * .84 : 0;
        rpm += (targetRpm - rpm) * (targetRpm > rpm ? .018 : .035); // turbine spool inertia
        boost = piloted && fuel && sprint && rpm > .78 && throttle > .8 && !overheated;
        heat = Math.clamp(heat + (boost ? .006 : -.003), 0, 1);
        if (heat >= 1) { overheated = true; boost = false; }
        if (heat <= .25) overheated = false; // hysteresis prevents boost chatter
        double error = wrap(lookYaw - yaw);
        double wantedTurn = piloted ? Math.clamp(error * .065 + (left ? -1.5 : 0) + (right ? 1.5 : 0), -3.2, 3.2) : 0;
        turn += (wantedTurn - turn) * .10f;
        yaw += turn;
        pitch += ((piloted ? Math.clamp(lookPitch, -48, 52) : 12) - pitch) * .045f;
        bank += (Math.clamp(-turn * 14, -42, 42) - bank) * .10f;
        if (piloted && !ground && speed > STALL && age >= rollReady && rollTick < 0) {
            if (left && !leftHeld) { if (age - lastLeft <= 7) startRoll(-1); lastLeft = age; }
            if (right && !rightHeld) { if (age - lastRight <= 7) startRoll(1); lastRight = age; }
        }
        leftHeld = left; rightHeld = right;
        if (rollTick >= 0 && ++rollTick >= 36) rollTick = -1;
        double target = fuel && piloted ? rpm * (boost ? MAX : CRUISE) : 0;
        speed += (target - speed) * (ground ? .025 : .018);
        // Induced drag in hard turns and climb costs energy. A dive gives back a bounded amount.
        speed = Math.clamp(speed - Math.abs(turn) * .0018 - Math.max(0, -pitch) * .000035
                + (ground ? 0 : Math.max(0, pitch) * .000025), 0, MAX);
        if (ground && backward && !forward) speed *= .8; // wheel brakes overcome idle thrust
    }
    private void startRoll(int direction) { rollTick = 0; rollDirection = direction; rollReady = age + 90; }
    float roll() {
        double t = rollTick < 0 ? 0 : rollTick / 36d;
        return bank + (float)(rollDirection * 360 * t * t * (3 - 2 * t));
    }
    boolean stalled() { return speed < STALL; }
    void bounce() { speed *= .18; throttle = 0; boost = false; pitch = -8; bank = 0; rollTick = -1; }
    static double wrap(double degrees) { return ((degrees % 360) + 540) % 360 - 180; }
    static float doppler(double radialBlocksPerTick) { return (float)Math.clamp(17 / (17 - radialBlocksPerTick), .78, 1.24); }
}
