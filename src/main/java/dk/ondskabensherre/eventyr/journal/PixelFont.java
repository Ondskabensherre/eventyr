package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.key.Key;

/**
 * Codepoints of the resource-pack font eventyr:pixel used to draw the journal map (see PIXEL_FONT.md).
 * Row glyph r is a 2x2 px white square 2·r px below the line top; space glyphs move the pen left or right.
 */
final class PixelFont {

    private PixelFont() {}

    static final Key FONT = Key.key("eventyr", "pixel");
    static final int ROWS = 64;
    /** Width of one map cell in pixels. */
    static final int CELL = 2;
    /** Advance of a row glyph in the pack (bitmap glyphs add 1 px). Cells are corrected to {@link #CELL} with spaces. */
    static final int ADVANCE = 3;

    private static final char ROW0 = '\uE000';
    private static final char[] NEG = {'\uF801', '\uF802', '\uF803', '\uF804', '\uF805', '\uF806', '\uF807', '\uF808'};
    private static final char POS1 = '\uF821';
    private static final char POS2 = '\uF822';

    /** The glyph of one cell in row {@code r} (0..63), including the correction space. */
    static String cell(int r) {
        char g = (char) (ROW0 + Math.max(0, Math.min(ROWS - 1, r)));
        return ADVANCE == CELL ? String.valueOf(g) : g + space(CELL - ADVANCE);
    }

    /** Characters that move the pen by {@code px} (negative = left). */
    static String space(int px) {
        StringBuilder sb = new StringBuilder();
        if (px < 0) {
            int n = -px;
            for (int bit = NEG.length - 1; bit >= 0; bit--) {
                int v = 1 << bit;
                while (n >= v) { sb.append(NEG[bit]); n -= v; }
            }
        } else {
            int n = px;
            while (n >= 2) { sb.append(POS2); n -= 2; }
            if (n == 1) sb.append(POS1);
        }
        return sb.toString();
    }
}
