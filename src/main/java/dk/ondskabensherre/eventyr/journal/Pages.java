package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;

import java.util.ArrayList;
import java.util.List;

/**
 * Lays out book pages line by line. Every line is measured ({@link TextWidth}) so a page never holds more than
 * {@link #LINES} rows; a line that is too wide is counted as the rows it will wrap into. An optional header (the
 * navigation bar, {@link #HEADER_ROWS} rows) is put on top of every page once the layout is done, so it knows the page's
 * place in the run ("2/3") for its page arrows. Page numbers are absolute (1-based) and include the {@code base} pages
 * before this builder.
 */
final class Pages {

    static final int LINES = 14;
    /** Rows taken by a header (see {@link Ui#header}). */
    static final int HEADER_ROWS = 2;

    /** Builds the header of a page from its absolute number and its place (1-based) among {@code count} pages. */
    interface Header {
        Component at(int page, int index, int count);
    }

    private final int base;
    private final List<TextComponent.Builder> done = new ArrayList<>();
    private Header header;
    private TextComponent.Builder page;
    private int used;

    Pages(int base) {
        this.base = base;
    }

    /** Puts this header on top of every page of this builder. */
    Pages header(Header header) {
        this.header = header;
        return this;
    }

    private int top() {
        return header == null ? 0 : HEADER_ROWS;
    }

    Pages line(Component c) {
        return line(c, TextWidth.of(c));
    }

    /** Adds one logical line that is {@code width} pixels wide. */
    Pages line(Component c, int width) {
        int rows = rows(width);
        if (page != null && used + rows > LINES) breakPage();
        if (page == null) start();
        if (used > top()) page.append(Component.newline());
        page.append(c);
        used += rows;
        return this;
    }

    /** Rows a line of {@code width} pixels takes once the client wraps it. */
    static int rows(int width) {
        return width <= TextWidth.LINE ? 1 : (width + 99) / 100;
    }

    private void start() {
        page = Component.text();
        used = top();
    }

    /** An empty line, unless the page just started. */
    Pages blank() {
        if (page != null && used > top() && used < LINES) {
            page.append(Component.newline());
            used++;
        }
        return this;
    }

    /** Starts a new page unless {@code rows} more rows still fit on this one. */
    Pages keep(int rows) {
        if (page != null && used + rows > LINES) breakPage();
        return this;
    }

    Pages breakPage() {
        if (page != null) done.add(page);
        page = null;
        used = 0;
        return this;
    }

    /** Absolute number of the page the next line goes to (assuming one row). */
    int nextPage() {
        int idx = done.size() + (page != null && used >= LINES ? 1 : 0);
        return base + idx + 1;
    }

    /** True when nothing but the header is on the current page yet. */
    boolean atTop() {
        return page == null || used <= top() || used >= LINES;
    }

    List<Component> finish() {
        breakPage();
        List<Component> out = new ArrayList<>(done.size());
        for (int i = 0; i < done.size(); i++) {
            Component body = done.get(i).build();
            if (header == null) { out.add(body); continue; }
            Component h = header.at(base + i + 1, i + 1, done.size());
            out.add(body.children().isEmpty() && body instanceof TextComponent t && t.content().isEmpty()
                    ? h : Component.text().append(h).append(Component.newline()).append(body).build());
        }
        return out;
    }
}
