package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.List;

/**
 * The journal's page vocabulary: chapter table (icon, colour, title), title bars, dividers and links.
 * Links to other entries run "/wiki &lt;target&gt;", which opens that entry's own book.
 */
final class Ui {

    private Ui() {}

    static final TextColor SET = TextColor.color(0x1F6E7A);
    static final TextColor MOB = TextColor.color(0x6A2A1A);
    static final TextColor BOSS = TextColor.color(0x8A1414);
    static final TextColor PLACE = TextColor.color(0x6A4A10);
    static final TextColor WATER = TextColor.color(0x1F57B5);
    static final TextColor ARCANE = TextColor.color(0x5A2FA8);
    static final TextColor DIVIDER = TextColor.color(0xB5A17E);

    /** One chapter of the wiki. */
    record Chapter(String key, String title, String icon, TextColor color) {}

    static final List<Chapter> CHAPTERS = List.of(
            new Chapter("weekly", "Weekly Challenges", "*", Tip.GOLD),
            new Chapter("weapons", "Weapons", "⚔", TextColor.color(0x8A1414)),
            new Chapter("tools", "Tools", "⛏", TextColor.color(0x5A4A3A)),
            new Chapter("armor", "Armor Sets", "◈", SET),
            new Chapter("accessories", "Trinkets & Totems", "✧", TextColor.color(0x7A2FB8)),
            new Chapter("consumables", "Consumables", "⚗", TextColor.color(0x2E7A2E)),
            new Chapter("materials", "Materials", "◆", TextColor.color(0x6A5020)),
            new Chapter("secret", "Secret Weapons", "✪", TextColor.color(0x000000)),
            new Chapter("mythics", "Mythics", "✵", TextColor.color(0xC21E3F)),
            new Chapter("bosses", "Bosses", "☠", BOSS),
            new Chapter("worldbosses", "World Bosses", "☄", TextColor.color(0x7A1F5A)),
            new Chapter("enemies", "Enemies", "⚑", MOB),
            new Chapter("structures", "Structures", "⌂", PLACE),
            new Chapter("quests", "Quests", "✎", Tip.LINK),
            new Chapter("secrets", "Secrets", "✦", Tip.HEAD),
            new Chapter("fish", "Fish Bestiary", "⚓", WATER),
            new Chapter("meals", "Meals", "♨", TextColor.color(0xB06000)),
            new Chapter("colosseum", "The Colosseum", "♛", TextColor.color(0x9A7400)),
            new Chapter("enchantments", "Enchantments", "✺", ARCANE),
            new Chapter("backpacks", "Backpacks", "▣", TextColor.color(0x6A4A2A)),
            new Chapter("gangs", "Gangs & Pets", "☻", TextColor.color(0x5A7A1A)),
            new Chapter("mage", "Emeralds & the Mage", "✦", TextColor.color(0x1F8A3A)));

    /** A section of the contents page: a small header over a few chapters. */
    record Group(String title, String icon, TextColor color, List<String> keys) {}

    /** How the contents page groups {@link #CHAPTERS}. A chapter missing here lands in the last group. */
    static final List<Group> GROUPS = List.of(
            new Group("Your gear", "⚔", TextColor.color(0x8A1414),
                    List.of("weapons", "tools", "armor", "accessories", "consumables", "materials", "enchantments", "backpacks")),
            new Group("The world", "⌂", PLACE, List.of("structures", "quests", "secrets")),
            new Group("Monsters", "☠", BOSS, List.of("enemies", "bosses", "worldbosses", "gangs")),
            new Group("Systems & fun", "✵", ARCANE, List.of("mythics", "secret", "colosseum", "fish", "meals", "mage")));

    /** The chapters of each group, in group order; chapters no group names are added to the last one. */
    static List<List<Chapter>> grouped() {
        List<List<Chapter>> out = new java.util.ArrayList<>();
        java.util.Set<String> placed = new java.util.HashSet<>();
        for (Group g : GROUPS) {
            List<Chapter> list = new java.util.ArrayList<>();
            for (String k : g.keys()) {
                for (Chapter c : CHAPTERS) if (c.key().equals(k) && placed.add(k)) list.add(c);
            }
            out.add(list);
        }
        for (Chapter c : CHAPTERS) if (!placed.contains(c.key())) out.getLast().add(c);
        return out;
    }

    static Chapter chapter(String key) {
        for (Chapter c : CHAPTERS) if (c.key.equals(key)) return c;
        return new Chapter(key, Lookup.pretty(key), "•", Tip.INK);
    }

    static int darken(int rgb) {
        return MapColors.shade(rgb, 0.62);
    }

    // ------------------------------------------------------------------ links

    /** Text that opens another wiki entry. */
    static Component link(String text, TextColor color, String target, String hover) {
        TextComponent c = Component.text(text, color);
        if (target == null) return hover == null ? c : c.hoverEvent(HoverEvent.showText(Component.text(hover, Tip.WHITE)));
        return c.clickEvent(ClickEvent.runCommand("/wiki " + target))
                .hoverEvent(HoverEvent.showText(Component.text(hover == null ? "Open " + text : hover, Tip.WHITE)
                        .append(Component.text("\nClick to open", Tip.DARK))));
    }

    /** An entry line: shows {@code tip} on hover and opens {@code target} on click (if any). */
    static Component entry(Component text, Component tip, String target) {
        Component hover = target == null ? tip : tip.append(Component.text("\n\nClick to open", Tip.DARK));
        Component c = text.hoverEvent(HoverEvent.showText(hover));
        return target == null ? c : c.clickEvent(ClickEvent.runCommand("/wiki " + target));
    }

    static Component link(String text, String target) {
        return link(text, Tip.LINK, target, null);
    }

    /** Text that turns to a page of the open book. */
    static Component page(String text, TextColor color, int page) {
        page = Math.max(1, page);                     // Adventure rejects page 0 (the hub's first, counting pass uses 0)
        return Component.text(text, color).clickEvent(ClickEvent.changePage(page))
                .hoverEvent(HoverEvent.showText(Component.text("Page " + page, Tip.WHITE)));
    }

    /** The two-row bar on top of every page: see {@link #nav} and {@link #title}. {@code hub} = the page is in the hub book. */
    static Pages.Header header(Chapter c, boolean hub) {
        return (page, index, count) -> nav(hub, page, index, count).append(Component.newline()).append(title(c, null));
    }

    /** Header for a chapter or entry book (opened through /wiki, so "Contents" reopens the hub). */
    static Pages.Header header(Chapter c) {
        return header(c, false);
    }

    /** "◀ Contents" (the hub's first page) on the left; "◀ 2/3 ▶" page arrows on the right when there are several pages. */
    static Component nav(boolean hub, int page, int index, int count) {
        Component home = Component.text("◀ Contents", Tip.LINK)
                .clickEvent(hub ? ClickEvent.changePage(1) : ClickEvent.runCommand("/wiki"))
                .hoverEvent(HoverEvent.showText(Component.text("Back to the journal's contents", Tip.WHITE)));
        if (count <= 1) return home;
        Component prev = index > 1
                ? Component.text("◀", Tip.LINK).clickEvent(ClickEvent.changePage(Math.max(1, page - 1)))
                        .hoverEvent(HoverEvent.showText(Component.text("Previous page", Tip.WHITE)))
                : Component.text("◀", DIVIDER);
        Component next = index < count
                ? Component.text("▶", Tip.LINK).clickEvent(ClickEvent.changePage(page + 1))
                        .hoverEvent(HoverEvent.showText(Component.text("Next page", Tip.WHITE)))
                : Component.text("▶", DIVIDER);
        int left = TextWidth.of("◀ Contents"), space = TextWidth.advance(' ');
        String of = " " + index + "/" + count + " ";
        if (left + space + TextWidth.of("◀" + of + "▶") > TextWidth.LINE - 2) of = of.strip();
        int right = TextWidth.of("◀" + of + "▶");
        int gap = Math.max(1, (TextWidth.LINE - left - right - 2) / space);
        return home.append(Component.text(" ".repeat(gap))).append(prev).append(Component.text(of, Tip.MUTED)).append(next);
    }

    /** The chapter row: icon and bold name (opening the chapter), plus an optional muted note. */
    static Component title(Chapter c, String right) {
        String title = TextWidth.fit(c.title(), TextWidth.LINE - 14 - (right == null ? 0 : TextWidth.of(right) + 4), true);
        Component t = Component.text(c.icon() + " ", c.color()).append(Component.text(title, c.color()).decorate(TextDecoration.BOLD));
        if (CHAPTERS.stream().anyMatch(ch -> ch.key().equals(c.key())))
            t = t.clickEvent(ClickEvent.runCommand("/wiki chapter:" + c.key()))
                    .hoverEvent(HoverEvent.showText(Component.text("Open the chapter " + c.title(), Tip.WHITE)));
        if (right != null) t = t.append(Component.text(" " + right, Tip.MUTED));
        return t;
    }

    /** Colour of key numbers in running text. */
    static final TextColor NUMBER = TextColor.color(0x9A3A00);
    private static final java.util.regex.Pattern NUMBERS =
            java.util.regex.Pattern.compile("[+-]?\\d+(?:[.,]\\d+)?(?:%|s\\b|m\\b|x\\b|/\\d+)?");

    /**
     * One line of running text with its numbers ("12", "+5%", "30s", "3/11") picked out in {@link #NUMBER}. Only the
     * colour changes, so the line keeps the width it was wrapped to.
     */
    static Component rich(String line, TextColor color) {
        java.util.regex.Matcher m = NUMBERS.matcher(line);
        if (!m.find()) return Component.text(line, color);
        TextComponent.Builder b = Component.text();
        int at = 0;
        do {
            if (m.start() > at) b.append(Component.text(line.substring(at, m.start()), color));
            b.append(Component.text(m.group(), NUMBER));
            at = m.end();
        } while (m.find());
        if (at < line.length()) b.append(Component.text(line.substring(at), color));
        return b.build();
    }

    /** A thin divider line across the page. */
    static Component divider() {
        return Component.text("─".repeat(12), DIVIDER);
    }

    /** "─ Title ─" section heading. */
    static Component section(String title) {
        String t = TextWidth.fit(title, TextWidth.LINE - 30);
        return Component.text("─ ", DIVIDER).append(Component.text(t, Tip.HEAD)).append(Component.text(" ─", DIVIDER));
    }
}
