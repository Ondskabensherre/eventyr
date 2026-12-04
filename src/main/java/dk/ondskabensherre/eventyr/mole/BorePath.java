package dk.ondskabensherre.eventyr.mole;

import java.util.*;

/** Incremental six-neighbour A*. Null from Terrain means wait for an asynchronous chunk load. */
public final class BorePath {
    public record Cell(int x, int y, int z) {
        public int distance(Cell b) { return Math.abs(x-b.x)+Math.abs(y-b.y)+Math.abs(z-b.z); }
    }
    public interface Terrain { Boolean open(Cell cell); }
    private record Node(Cell cell, double cost, double score) {}
    private final PriorityQueue<Node> queue = new PriorityQueue<>(Comparator.comparingDouble(Node::score).thenComparingDouble(n -> -n.cost()));
    private final Map<Cell, Double> costs = new HashMap<>();
    private final Map<Cell, Cell> parent = new HashMap<>();
    private final Set<Cell> closed = new HashSet<>(), preferred;
    private final Cell start, goal;
    private final Terrain terrain;
    private final double heuristic;
    private List<Cell> result;
    private boolean failed;
    public BorePath(Cell start, Cell goal, Terrain terrain, Set<Cell> preferred) {
        this.start=start; this.goal=goal; this.terrain=terrain; this.preferred=preferred;
        heuristic=preferred.isEmpty()?1.35:.65;
        costs.put(start, 0.0); queue.add(new Node(start, 0, start.distance(goal)*heuristic));
    }
    public void step(int budget, long deadline) {
        for (int i=0; i<budget && result==null && !failed && System.nanoTime()<deadline; i++) {
            Node node=queue.poll();
            if (node==null || closed.size()>40_000) { failed=true; return; }
            Cell c=node.cell();
            if (closed.contains(c)) continue;
            if (c.equals(goal)) {
                ArrayList<Cell> path=new ArrayList<>();
                for (Cell k=c; k!=null; k=parent.get(k)) path.add(k);
                Collections.reverse(path); result=List.copyOf(path); return;
            }
            Cell[] next={new Cell(c.x+1,c.y,c.z),new Cell(c.x-1,c.y,c.z),new Cell(c.x,c.y,c.z+1),
                    new Cell(c.x,c.y,c.z-1),new Cell(c.x,c.y+1,c.z),new Cell(c.x,c.y-1,c.z)};
            // Head toward the destination first; a blocked direct line naturally searches around it.
            Arrays.sort(next, Comparator.comparingInt(k -> k.distance(goal)));
            for (Cell n:next) {
                if(System.nanoTime()>=deadline){queue.add(node);return;}
                if (closed.contains(n) || n.distance(start)+n.distance(goal)>start.distance(goal)+160) continue;
                Boolean open=terrain.open(n);
                if (open==null) { queue.add(node); return; }
                if (!open) continue;
                double cost=node.cost()+(preferred.contains(n)?.65:1.35)+(n.y!=c.y?.3:0);
                if (cost>=costs.getOrDefault(n,Double.POSITIVE_INFINITY)) continue;
                costs.put(n,cost); parent.put(n,c); queue.add(new Node(n,cost,cost+n.distance(goal)*heuristic));
            }
            closed.add(c);
        }
    }
    public List<Cell> result() { return result; }
    public boolean failed() { return failed; }
}
