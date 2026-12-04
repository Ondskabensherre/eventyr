package dk.ondskabensherre.eventyr.end;

/** Tick-driven encounter rules, independent of entities and server clocks. Sized pools only grow with party power. */
public final class HydraHealth {
    public static final double HEAD = 18_360, BODY = 45_900, EXPOSED = 1.25;
    public static final int REGROW_TICKS = 400;
    static final double HEAD_SECONDS = 66, HEART_SECONDS = 342; // owner 2026-11-06: Hydra 50% more than a world boss (3x66+342 = 540 s = 1.5 x 360 s)
    public enum State { ALIVE, STUMP, BURNED }
    public final double[] heads = {HEAD, HEAD, HEAD};
    public final State[] state = {State.ALIVE, State.ALIVE, State.ALIVE};
    public final int[] regrowAt = new int[3];
    public double body = BODY;
    private double scale = 1;
    private final double[] headScales={1,1,1};
    private int fighters = 1;
    private boolean powerInitialized;

    public static double scaling(int players) { return 1 + .75 * (Math.max(1, players) - 1); }
    public double scale() { return scale; }
    public double damageScale() { return 1 + .10 * (fighters - 1); }
    /** Task40 effective DPS already includes combat duty. Owner 2026-11-06: "Hydra must not be heavy for the 5 of us" -
     *  aim at ~6 minutes of effective damage (was 17.5). */
    public void growPower(double partyDps, int count) {
        growPower(new double[]{partyDps,partyDps,partyDps,partyDps},count);
    }
    /**
     * Owner 2026-11-06: "not too long to kill ... just the starwarden level and time to kill ... we would be 2 players
     * more when taking hydra". Sized like the Starwarden, not from gear: hydra_health (config end.hydra_health, default
     * 18,000) x (1 + 0.5 per extra fighter), split 15% per head and 55% for the heart. Grows only when more fighters join;
     * progress is kept as a fraction. The DPS argument is ignored.
     */
    public void growPower(double[] poolDps, int count) {
        fighters = Math.max(fighters, Math.max(1, count));
        double base = dk.ondskabensherre.eventyr.Eventyr.get().getConfig().getDouble("end.hydra_health", 18000);
        double total = Math.max(1000, base) * (1 + .5 * (Math.min(6, fighters) - 1));
        double headNext = total * .15 / HEAD, bodyNext = total * .55 / BODY;
        for (int h = 0; h < 3; h++) {
            if (!powerInitialized || headNext > headScales[h]) { heads[h] *= headNext / headScales[h]; headScales[h] = headNext; }
        }
        if (!powerInitialized) { body *= bodyNext / scale; scale = bodyNext; powerInitialized = true; }
        else if (bodyNext > scale && !dead()) { body *= bodyNext / scale; scale = bodyNext; }
    }
    public double maximum(int part) { return part < 0 ? BODY*scale : HEAD*headScales[part]; }
    public void grow(int count) {
        if (count <= fighters) return;
        double next = scaling(count), ratio = next / scale;
        body *= ratio;
        for (int h = 0; h < 3; h++) heads[h] *= ratio;
        for (int h = 0; h < 3; h++) headScales[h] *= ratio;
        fighters = count; scale = next;
    }
    public double hit(int part, double damage, int tick) {
        return hit(part, damage, tick, false);
    }
    public double hit(int part, double damage, int tick, boolean ranged) {
        if (!Double.isFinite(damage) || damage <= 0 || dead()) return 0;
        if (part < 0) {
            if (!exposed() && !ranged) return 0;
            // Ranged pressure can chip the ward, but never bypass the three required seals.
            double multiplier = exposed() ? EXPOSED : .30;
            double spent = Math.min(Math.max(0, body - (exposed() ? 0 : 1)), damage * multiplier); body -= spent;
            return spent / multiplier;
        }
        if (part > 2 || state[part] != State.ALIVE) return 0;
        double spent = Math.min(heads[part], damage); heads[part] -= spent;
        if (heads[part] <= 0) { state[part] = State.STUMP; regrowAt[part] = tick + REGROW_TICKS; }
        return spent;
    }
    public boolean burn(int head) {
        if (head < 0 || head > 2 || state[head] != State.STUMP) return false;
        state[head] = State.BURNED; return true;
    }
    public boolean regrow(int head, int tick) {
        if (state[head] != State.STUMP || tick < regrowAt[head]) return false;
        state[head] = State.ALIVE; heads[head] = maximum(head) * .45; return true;
    }
    public int burned() { int n = 0; for (State s : state) if (s == State.BURNED) n++; return n; }
    public boolean exposed() { return burned() == 3; }
    public boolean dead() { return body <= 0; }
    private int reachedPhase;
    public int phase() {
        int next=exposed() ? body<=BODY*scale*.35?3:2 : progress()<=.46?3:progress()<=.70?2:burned()>0?1:0;
        reachedPhase=Math.max(reachedPhase,next);
        return reachedPhase;
    }
    public String phaseName() { return switch (phase()) {
        case 0 -> "I · Three Hungers"; case 1 -> "II · Cauterized Fury";
        case 2 -> "III · Triune Reckoning"; default -> "IV · The Last Void Tide";
    }; }
    public double progress() {
        double remaining = body / EXPOSED;
        for (double hp : heads) remaining += hp;
        double total=maximum(-1)/EXPOSED;for(int h=0;h<3;h++)total+=maximum(h);
        return Math.max(0, Math.min(1, remaining / total));
    }
}
