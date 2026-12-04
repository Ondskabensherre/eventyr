package dk.ondskabensherre.eventyr.end;

import java.util.*;

/** A true rolling two-second budget per owner and pool; gear swaps, summons and regrowth share it. */
public final class HydraBurst {
    private record Key(UUID owner,int part) {}
    private record Hit(int tick,double fraction) {}
    private final Map<Key,Deque<Hit>> hits=new HashMap<>();
    public double take(UUID owner,int part,int tick,double maximum,double requested) {
        if(!Double.isFinite(requested)||requested<=0)return 0;
        Deque<Hit> recent=hits.computeIfAbsent(new Key(owner,part),k->new ArrayDeque<>());
        while(!recent.isEmpty() && tick-recent.getFirst().tick()>=40)recent.removeFirst();
        double used=recent.stream().mapToDouble(Hit::fraction).sum();
        double amount=Math.min(requested,Math.max(0,.06-used)*maximum);
        if(amount>0)recent.addLast(new Hit(tick,amount/maximum));
        return amount;
    }
}
