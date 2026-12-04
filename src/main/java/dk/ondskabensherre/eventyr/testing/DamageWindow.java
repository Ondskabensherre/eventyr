package dk.ondskabensherre.eventyr.testing;

import java.util.ArrayDeque;

/** Fixed rolling ten-second window, not lifetime DPS or division by a near-zero first-hit interval. */
public final class DamageWindow {
    private record Hit(long at,double damage) {}
    private final ArrayDeque<Hit> hits=new ArrayDeque<>();
    public void add(long now,double amount){if(Double.isFinite(amount)&&amount>0)hits.addLast(new Hit(now,amount));prune(now);}
    private void prune(long now){while(!hits.isEmpty()&&now-hits.peekFirst().at()>=10_000)hits.removeFirst();}
    public double dps(long now){prune(now);return hits.stream().mapToDouble(Hit::damage).sum()/10;}
}
