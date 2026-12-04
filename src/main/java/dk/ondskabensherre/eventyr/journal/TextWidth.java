package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.ObjectComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.ArrayList;
import java.util.List;

/**
 * Pixel advances of the vanilla default font, used to lay out book pages (a page line is 114 px wide).
 * Unknown (non-ASCII) glyphs are measured generously so a line never wraps unexpectedly.
 */
final class TextWidth {

    private TextWidth() {}

    /** Width of a book page line in pixels. */
    static final int LINE = 114;

    static int of(String s, boolean bold) {
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            int a = advance(cp);
            if (a > 0 && bold) a++;
            w += a;
        }
        return w;
    }

    static int of(String s) {
        return of(s, false);
    }

    /** Width of a whole component tree (text in the default font; other fonts count as zero). */
    static int of(Component c) {
        return of(c, false);
    }

    private static int of(Component c, boolean boldParent) {
        TextDecoration.State st = c.decoration(TextDecoration.BOLD);
        boolean bold = st == TextDecoration.State.TRUE || (st == TextDecoration.State.NOT_SET && boldParent);
        int w = 0;
        if (c.font() == null || c.font().equals(net.kyori.adventure.key.Key.key("minecraft", "default"))) {
            if (c instanceof TextComponent t) w += of(t.content(), bold);
            else if (c instanceof TranslatableComponent) w += 70;
            else if (c instanceof ObjectComponent) w += 9;
        } else {
            return 0;
        }
        for (Component child : c.children()) w += of(child, bold);
        return w;
    }

    static int advance(int cp) {
        if (cp >= 0xE000 && cp <= 0xF8FF) return 0; // private-use glyphs are measured by their callers
        return switch (cp) {
            case ' ' -> 4;
            case '!', ',', '.', ':', ';', '|', '\'', 'i' -> 2;
            case '`', 'l' -> 3;
            case 'I', 't', '[', ']' -> 4;
            case '"', '(', ')', '*', '<', '>', 'f', 'k', '{', '}' -> 5;
            case '@', '~' -> 7;
            case '·' -> 3;
            case '\n' -> 0;
            default -> cp < 128 ? 6 : 9;
        };
    }

    /** Cuts {@code s} so it fits in {@code px}, adding "…" when something was cut. */
    static String fit(String s, int px, boolean bold) {
        if (of(s, bold) <= px) return s;
        int ell = advance('…') + (bold ? 1 : 0);
        StringBuilder sb = new StringBuilder();
        int w = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            int a = advance(cp) + (bold && advance(cp) > 0 ? 1 : 0);
            if (w + a + ell > px) break;
            sb.appendCodePoint(cp);
            w += a;
            i += Character.charCount(cp);
        }
        return sb.toString().stripTrailing() + "…";
    }

    static String fit(String s, int px) {
        return fit(s, px, false);
    }

    /** Greedy word wrap to lines of at most {@code px} pixels (a too long word is cut). */
    static List<String> wrap(String text, int px) {
        List<String> lines = new ArrayList<>();
        if (text == null) return lines;
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (word.isEmpty()) continue;
            if (of(word) > px) word = fit(word, px);
            String next = line.length() == 0 ? word : line + " " + word;
            if (of(next) > px && line.length() > 0) {
                lines.add(line.toString());
                line.setLength(0);
                line.append(word);
            } else {
                line.setLength(0);
                line.append(next);
            }
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }
}
