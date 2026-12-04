package dk.ondskabensherre.eventyr.track;

import dk.ondskabensherre.eventyr.recipebook.RecipeIndex;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves a goal into its crafting tree from the recipe browser's index and works out what is still missing against a
 * set of carried stacks: held items are used up first (an intermediate already carried closes its whole branch),
 * whatever is left is crafted from its ingredients, down to raw materials. Recipes that would loop back into the
 * current branch, and "uncrafting" recipes (a block back into nine ingots), are never followed; depth is capped.
 * The per-item recipe choice is cached until the index changes. Main thread only.
 */
final class GoalTree {

    static final int MAX_DEPTH = 6;

    /** One item of the tree, summed over every branch it appears in. */
    static final class Line {
        final String ref;
        final String name;
        final String hint;
        int have;
        int need;
        int depth = Integer.MAX_VALUE;
        /** Crafted here (it has a usable recipe); false for raw materials. */
        boolean craft;
        /** Crafted and every ingredient of the remaining crafts is already carried. */
        boolean ready = true;

        Line(String ref, String name, String hint) {
            this.ref = ref;
            this.name = name;
            this.hint = hint;
        }

        boolean done() {
            return have >= need;
        }
    }

    /** {@code next} is the reference to craft now (possibly the goal itself), or null. */
    record Result(String goal, String name, int rgb, List<Line> lines, String next, boolean goalReady,
                  int maxDepth, int guarded, boolean cycle) {}

    private Object version;
    private final Map<String, Optional<RecipeIndex.Node>> nodes = new HashMap<>();
    private final Map<String, List<RecipeIndex.Craft>> usable = new HashMap<>();

    void clear() {
        version = null;
        nodes.clear();
        usable.clear();
    }

    private void check() {
        Object v = RecipeIndex.version();
        if (v != version) {
            clear();
            version = v;
        }
    }

    RecipeIndex.Node node(String ref) {
        check();
        return nodes.computeIfAbsent(ref, r -> Optional.ofNullable(RecipeIndex.node(r))).orElse(null);
    }

    /** The recipes worth following for an item: not using the item itself, not undoing a compression. */
    private List<RecipeIndex.Craft> usable(String ref) {
        List<RecipeIndex.Craft> cached = usable.get(ref);
        if (cached != null) return cached;
        RecipeIndex.Node n = node(ref);
        List<RecipeIndex.Craft> out = new ArrayList<>();
        if (n != null) {
            for (RecipeIndex.Craft c : n.recipes()) {
                boolean ok = true;
                for (List<String> cell : c.cells()) {
                    if (cell.contains(ref)) ok = false;
                    else if (c.count() > 1 && cell.size() == 1 && makesFrom(cell.getFirst(), ref)) ok = false;
                    if (!ok) break;
                }
                if (ok) out.add(c);
            }
        }
        out = List.copyOf(out);
        usable.put(ref, out);
        return out;
    }

    /** True if one of {@code ref}'s recipes uses {@code ingredient}. */
    private boolean makesFrom(String ref, String ingredient) {
        RecipeIndex.Node n = node(ref);
        if (n == null) return false;
        for (RecipeIndex.Craft c : n.recipes()) for (List<String> cell : c.cells()) if (cell.contains(ingredient)) return true;
        return false;
    }

    /** True if the goal has a recipe the tracker can follow. */
    boolean trackable(String ref) {
        return node(ref) != null && !usable(ref).isEmpty();
    }

    // ------------------------------------------------------------------ resolving

    /** Carried stacks with how much of each is still unassigned. */
    private static final class Pool {
        final ItemStack[] stacks;
        final int[] left;

        Pool(List<ItemStack> carried) {
            stacks = carried.toArray(ItemStack[]::new);
            left = new int[stacks.length];
            for (int i = 0; i < stacks.length; i++) left[i] = stacks[i].getAmount();
        }

        int count(String ref) {
            int n = 0;
            for (int i = 0; i < stacks.length; i++) if (left[i] > 0 && RecipeIndex.matches(ref, stacks[i])) n += left[i];
            return n;
        }

        int take(String ref, int want) {
            int got = 0;
            for (int i = 0; i < stacks.length && got < want; i++) {
                if (left[i] <= 0 || !RecipeIndex.matches(ref, stacks[i])) continue;
                int t = Math.min(left[i], want - got);
                left[i] -= t;
                got += t;
            }
            return got;
        }
    }

    private final class Run {
        final Pool pool;
        final Map<String, Line> lines = new LinkedHashMap<>();
        final Deque<String> path = new ArrayDeque<>();
        int maxDepth;
        int guarded;
        boolean cycle;

        Run(List<ItemStack> carried) {
            pool = new Pool(carried);
        }

        /** Needs {@code n} of {@code ref}; true if all of it is carried. */
        boolean need(String ref, int n, int depth) {
            if (path.contains(ref)) cycle = true; // never happens: choose() keeps branches loop-free
            maxDepth = Math.max(maxDepth, depth);
            RecipeIndex.Node node = node(ref);
            Line line = lines.computeIfAbsent(ref, r -> new Line(r, node == null ? r : node.name(), node == null ? "" : node.hint()));
            line.depth = Math.min(line.depth, depth);
            int have = pool.take(ref, n);
            line.have += have;
            line.need += n;
            int rest = n - have;
            if (rest <= 0) return true;
            RecipeIndex.Craft r = depth >= MAX_DEPTH ? null : choose(ref);
            if (r == null) {
                if (node != null && !node.recipes().isEmpty()) guarded++;
                return false;
            }
            line.craft = true;
            path.push(ref);
            boolean ready = ingredients(r, (rest + r.count() - 1) / r.count(), depth + 1);
            path.pop();
            line.ready &= ready;
            return false;
        }

        /** The first usable recipe whose every cell has an option outside the current branch. */
        RecipeIndex.Craft choose(String ref) {
            outer:
            for (RecipeIndex.Craft c : usable(ref)) {
                for (List<String> cell : c.cells()) if (pick(cell) == null) continue outer;
                return c;
            }
            return null;
        }

        /** The option of a cell the player carries most of, never one in the current branch (or the item itself). */
        String pick(List<String> cell) {
            String best = null;
            int most = -1;
            for (String alt : cell) {
                if (path.contains(alt) || (!path.isEmpty() && alt.equals(path.peek()))) continue;
                int c = pool.count(alt);
                if (c > most) {
                    most = c;
                    best = alt;
                }
            }
            return best;
        }

        /** Every cell of {@code crafts} crafts of a recipe; true if all ingredients are carried. */
        boolean ingredients(RecipeIndex.Craft r, int crafts, int depth) {
            Map<List<String>, Integer> cells = new LinkedHashMap<>();
            for (List<String> cell : r.cells()) cells.merge(cell, 1, Integer::sum);
            boolean all = true;
            for (Map.Entry<List<String>, Integer> e : cells.entrySet()) {
                String alt = pick(e.getKey());
                if (alt == null) continue;
                all &= need(alt, e.getValue() * crafts, depth);
            }
            return all;
        }
    }

    /** The tree for one of {@code goal}, against the carried stacks (the goal itself is never taken from them). */
    Result build(String goal, List<ItemStack> carried) {
        RecipeIndex.Node root = node(goal);
        Run run = new Run(carried);
        boolean ready = false;
        if (root != null) {
            run.path.push(goal);
            RecipeIndex.Craft r = run.choose(goal);
            if (r != null) ready = run.ingredients(r, 1, 1);
            run.path.pop();
        }
        List<Line> lines = new ArrayList<>(run.lines.values());
        Line next = null;
        for (Line l : lines) {
            if (l.craft && l.ready && !l.done() && (next == null || l.depth > next.depth)) next = l;
        }
        String nextRef = next != null ? next.ref : ready ? goal : null;
        return new Result(goal, root == null ? goal : root.name(), root == null ? 0xFFFFFF : root.rgb(), lines, nextRef, ready,
                run.maxDepth, run.guarded, run.cycle);
    }
}
