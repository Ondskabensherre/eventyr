package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import org.bukkit.World;
import org.bukkit.WorldBorder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Draws one map page as text in the eventyr:pixel font (see PIXEL_FONT.md): 56 × 60 cells of 2 px on 12 book lines,
 * terrain from the {@link MapCache}, grey where the viewer has not been, plus markers. Every 8-column block of a line
 * carries a hover ("x, z · biome" and the markers in it) and a click that drops a waypoint there.
 */
final class MapRenderer {

    static final int COLS = 56;
    static final int LINES = 12;
    static final int ROWS = LINES * 5;
    static final int SEG = 8;
    private static final double W = COLS * PixelFont.CELL;
    private static final double H = LINES * 9;
    /** Stay well below the 32,767-character page limit of written books. */
    private static final int PAGE_BUDGET = 30_000;
    /** {colour merge threshold, hover width in segments}, tried in order until the page fits. */
    private static final int[][] ATTEMPTS = {{0, 1}, {120, 1}, {400, 1}, {900, 1}, {900, 2}, {1800, 2}, {1800, 4}, {3600, 4},
            {7000, 7}, {14000, 7}, {20000, 7}, {30000, 7}, {Integer.MAX_VALUE, 7}};

    enum Zoom {
        NEARBY("Nearby", 128, true), REGION("Region", 512, true), FAR("Far", 2048, false), WORLD("The World", 0, false);

        final String title;
        final int span;
        final boolean detail;

        Zoom(String title, int span, boolean detail) {
            this.title = title;
            this.span = span;
            this.detail = detail;
        }
    }

    enum Shape { ARROW, SMALL_ARROW, DIAMOND, CROSS, SQUARE }

    /** Something drawn on top of the terrain. {@code clamp} keeps it on the map edge when it is outside. */
    record Marker(double x, double z, int color, Shape shape, float yaw, String label, boolean clamp) {}

    private final MapCache cache;

    MapRenderer(MapCache cache) {
        this.cache = cache;
    }

    /** The view a page shows: centre and blocks per pixel. */
    record View(double cx, double cz, double scale) {}

    static View view(Zoom zoom, double px, double pz, World world) {
        if (zoom != Zoom.WORLD) return new View(px, pz, zoom.span / W);
        WorldBorder b = world.getWorldBorder();
        double size = Math.min(b.getSize(), 20_000);
        return new View(b.getCenter().getX(), b.getCenter().getZ(), size * 1.04 / W);
    }

    /** The 12 map lines of a page (no title, no legend), already in the pixel font. */
    Component render(World world, Zoom zoom, View v, List<MapCache.Explored> explored, List<Marker> markers) {
        String wn = world.getName();
        WorldBorder border = world.getWorldBorder();
        double bx = border.getCenter().getX(), bz = border.getCenter().getZ(), half = border.getSize() / 2;
        int[][] grid = new int[ROWS][COLS];
        boolean[][] inside = new boolean[ROWS][COLS];
        for (int ri = 0; ri < ROWS; ri++) {
            double wz = v.cz + (rowY(ri) - H / 2) * v.scale;
            for (int c = 0; c < COLS; c++) {
                double wx = v.cx + (c * 2 + 1 - W / 2) * v.scale;
                boolean in = Math.abs(wx - bx) <= half && Math.abs(wz - bz) <= half;
                inside[ri][c] = in;
                grid[ri][c] = in ? terrain(wn, wx, wz, zoom, v.scale, explored) : MapColors.OUTSIDE;
            }
        }
        for (int ri = 0; ri < ROWS; ri++) {
            for (int c = 0; c < COLS; c++) {
                if (!inside[ri][c]) continue;
                if ((c > 0 && !inside[ri][c - 1]) || (c < COLS - 1 && !inside[ri][c + 1])
                        || (ri > 0 && !inside[ri - 1][c]) || (ri < ROWS - 1 && !inside[ri + 1][c])) grid[ri][c] = MapColors.BORDER;
            }
        }
        Map<Integer, List<String>> labels = new HashMap<>();
        for (Marker m : markers) draw(grid, v, m, labels);
        Hover hover = (line, s0, g) -> {
            double wx = v.cx + ((s0 * SEG + g * SEG / 2.0) * 2 - W / 2) * v.scale;
            double wz = v.cz + (line * 9 + 4.5 - H / 2) * v.scale;
            int ix = (int) Math.floor(wx), iz = (int) Math.floor(wz);
            String place;
            if (Math.abs(wx - bx) > half || Math.abs(wz - bz) > half) place = "Beyond the border";
            else if (!explored(explored, wn, ix >> 4, iz >> 4)) place = "Unexplored";
            else place = Wiki.RegionNames.biome(cache.biome(wn, ix >> 4, iz >> 4));
            StringBuilder h = new StringBuilder(ix + ", " + iz + " · " + place);
            for (int s = s0; s < Math.min(s0 + g, COLS / SEG); s++)
                for (String l : labels.getOrDefault(line * (COLS / SEG) + s, List.of())) h.append('\n').append(l);
            return new String[]{h.toString(), "/wp add Marker " + ix + " " + iz};
        };
        Component best = null;
        for (int[] attempt : ATTEMPTS) {
            best = build(grid, attempt[0], attempt[1], hover);
            if (GsonComponentSerializer.gson().serialize(best).length() <= PAGE_BUDGET) break;
        }
        return best;
    }

    /** Hover text and click command for {@code g} segments starting at segment {@code s0} of a line. */
    private interface Hover { String[] at(int line, int s0, int g); }

    /** Pixel y (centre) of a cell row inside the map area. The fifth row of a line is half hidden by the next line. */
    private static double rowY(int ri) {
        int line = ri / 5, r = ri % 5;
        return line * 9 + (r == 4 ? 8.5 : r * 2 + 1);
    }

    private int terrain(String world, double wx, double wz, Zoom zoom, double scale, List<MapCache.Explored> explored) {
        if (zoom.detail) {
            int bx = (int) Math.floor(wx), bz = (int) Math.floor(wz);
            if (!explored(explored, world, bx >> 4, bz >> 4)) return MapColors.UNEXPLORED;
            int c = cache.detail(world, bx, bz);
            if (c < 0) c = cache.overview(world, bx >> 4, bz >> 4);
            return c < 0 ? MapColors.UNEXPLORED : c;
        }
        double r = scale * 0.6;
        double[][] probes = scale > 24 ? new double[][]{{0, 0}, {-r, -r}, {r, r}, {-r, r}, {r, -r}} : new double[][]{{0, 0}};
        for (double[] o : probes) {
            int cx = (int) Math.floor(wx + o[0]) >> 4, cz = (int) Math.floor(wz + o[1]) >> 4;
            if (!explored(explored, world, cx, cz)) continue;
            int c = cache.overview(world, cx, cz);
            if (c >= 0) return c;
        }
        return MapColors.UNEXPLORED;
    }

    private static boolean explored(List<MapCache.Explored> list, String world, int cx, int cz) {
        for (MapCache.Explored e : list) if (e.has(world, cx, cz)) return true;
        return false;
    }

    // ------------------------------------------------------------------ markers

    private static void draw(int[][] grid, View v, Marker m, Map<Integer, List<String>> labels) {
        double mx = W / 2 + (m.x - v.cx) / v.scale;
        double my = H / 2 + (m.z - v.cz) / v.scale;
        boolean off = mx < 0 || mx >= W || my < 0 || my >= H;
        if (off && !m.clamp) return;
        if (off) {
            mx = Math.max(2, Math.min(W - 3, mx));
            my = Math.max(2, Math.min(H - 3, my));
        }
        double dx = -Math.sin(Math.toRadians(m.yaw)), dy = Math.cos(Math.toRadians(m.yaw));
        Shape shape = off ? Shape.SQUARE : m.shape;
        for (int pass = 0; pass < 2; pass++) {
            double grow = pass == 0 ? 1.6 : 0;
            int color = pass == 0 ? 0x141414 : m.color;
            for (int ri = 0; ri < ROWS; ri++) {
                double py = rowY(ri) - my;
                if (Math.abs(py) > 8) continue;
                for (int c = 0; c < COLS; c++) {
                    double px = c * 2 + 1 - mx;
                    if (Math.abs(px) > 8) continue;
                    if (inside(shape, px, py, dx, dy, grow, off)) grid[ri][c] = color;
                }
            }
        }
        if (m.label != null) {
            int line = (int) Math.max(0, Math.min(LINES - 1, Math.floor(my / 9)));
            int seg = (int) Math.max(0, Math.min(COLS / SEG - 1, Math.floor(mx / (SEG * 2))));
            labels.computeIfAbsent(line * (COLS / SEG) + seg, k -> new ArrayList<>()).add(m.label + (off ? " (off the map)" : ""));
        }
    }

    private static boolean inside(Shape s, double px, double py, double dx, double dy, double grow, boolean small) {
        switch (s) {
            case ARROW, SMALL_ARROW -> {
                double k = s == Shape.ARROW ? 1.0 : 0.7;
                double lx = (px * -dy + py * dx) / k;
                double ly = -(px * dx + py * dy) / k;
                return inArrow(lx, ly, grow / k);
            }
            case DIAMOND -> {
                return Math.abs(px) + Math.abs(py) <= 3.2 + grow;
            }
            case CROSS -> {
                return (Math.abs(px) <= 1 + grow && py >= -4.5 - grow && py <= 3.5 + grow)
                        || (Math.abs(py + 1.5) <= 1 + grow && Math.abs(px) <= 3 + grow);
            }
            default -> {
                double r = (small ? 1.6 : 2.2) + grow;
                return Math.abs(px) <= r && Math.abs(py) <= r;
            }
        }
    }

    /** The classic map arrow: tip up, notched base. Local coordinates, y down. */
    private static boolean inArrow(double x, double y, double grow) {
        double[][] pts = {{0, -5.5 - grow}, {4 + grow, 4 + grow}, {0, 1.5 + grow * 0.5}, {-4 - grow, 4 + grow}};
        boolean in = false;
        for (int i = 0, j = pts.length - 1; i < pts.length; j = i++) {
            double xi = pts[i][0], yi = pts[i][1], xj = pts[j][0], yj = pts[j][1];
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }

    // ------------------------------------------------------------------ text

    private static Component build(int[][] grid, int threshold, int group, Hover hover) {
        TextComponent.Builder block = Component.text().font(PixelFont.FONT);
        int segs = COLS / SEG;
        for (int line = 0; line < LINES; line++) {
            if (line > 0) block.append(Component.newline());
            for (int s0 = 0; s0 < segs; s0 += group) {
                int g = Math.min(group, segs - s0);
                String[] h = hover.at(line, s0, g);
                block.append(group(grid, line, s0, g, threshold)
                        .hoverEvent(HoverEvent.showText(Component.text(h[0])))
                        .clickEvent(ClickEvent.runCommand(h[1])));
            }
        }
        return block.build();
    }

    /** {@code g} 8-column segments of one line: each draws its 5 rows, stepping back 16 px between rows. */
    private static TextComponent group(int[][] grid, int line, int s0, int g, int threshold) {
        Map<Integer, Integer> counts = new HashMap<>();
        for (int r = 0; r < 5; r++)
            for (int c = s0 * SEG; c < (s0 + g) * SEG; c++) counts.merge(grid[line * 5 + r][c], 1, Integer::sum);
        int dominant = counts.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(0);
        TextComponent.Builder seg = Component.text().color(TextColor.color(dominant));
        StringBuilder run = new StringBuilder();
        int runColor = Integer.MIN_VALUE;
        boolean first = true;
        for (int s = s0; s < s0 + g; s++) {
            for (int r = 0; r < 5; r++) {
                for (int c = s * SEG; c < (s + 1) * SEG; c++) {
                    int color = grid[line * 5 + r][c];
                    boolean same = runColor != Integer.MIN_VALUE
                            && (color == runColor || (threshold > 0 && MapColors.distance(color, runColor) <= threshold));
                    if (!same) {
                        if (runColor != Integer.MIN_VALUE) {
                            flush(seg, run, runColor, dominant, first);
                            first = false;
                        }
                        runColor = color;
                    }
                    run.append(PixelFont.cell(r));
                }
                if (r < 4) run.append(PixelFont.space(-SEG * PixelFont.CELL));
            }
        }
        flush(seg, run, runColor, dominant, first);
        return seg.build();
    }

    /** Appends a finished run; a leading run in the segment's own colour becomes the segment's text (smaller JSON). */
    private static void flush(TextComponent.Builder seg, StringBuilder run, int color, int dominant, boolean first) {
        if (run.isEmpty()) return;
        if (color == dominant && first) seg.content(run.toString());
        else seg.append(color == dominant ? Component.text(run.toString()) : Component.text(run.toString(), TextColor.color(color)));
        run.setLength(0);
    }
}
