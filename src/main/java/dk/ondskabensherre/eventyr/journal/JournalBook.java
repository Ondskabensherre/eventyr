package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Builds the books of the Wayfarer's Journal. The hub (right-click, /wiki) holds the contents with progress counters,
 * the "Start here" guide, "What next?", the A–Z picker, four live map pages and the waypoint list. Everything else
 * opens as its own small book through /wiki &lt;target&gt; (chapter:bosses, item:flintblade, az:f, a search word …),
 * which keeps every book far below the 100-page limit and makes every entry one click from its relatives.
 * Wiki books are cached per player until content or the player's progress changes.
 */
final class JournalBook {

    private static final int MAX_PAGES = 100;
    private static final int WAYPOINTS_PER_PAGE = 6;
    private static final int MAX_WAYPOINT_PAGES = 3;

    private JournalBook() {}

    static Book book(Player p, List<Component> pages) {
        List<Component> list = pages.isEmpty() ? List.of(Component.text("This page is empty.", Tip.MUTED)) : pages;
        if (list.size() > MAX_PAGES) list = list.subList(0, MAX_PAGES);
        return Book.book(Component.text("Wayfarer's Journal"), Component.text(p.getName()), list);
    }

    // ------------------------------------------------------------------ hub

    static final Ui.Chapter START = new Ui.Chapter("hub", "Start here", "◆", Tip.HEAD);
    static final Ui.Chapter NEXT = new Ui.Chapter("hub", "What next?", "➤", TextColor.color(0x1F6E3A));
    static final Ui.Chapter AZ = new Ui.Chapter("hub", "A–Z index", "Ⓐ", Tip.HEAD);
    static final Ui.Chapter WAYPOINTS = new Ui.Chapter("hub", "Waypoints", "◆", Tip.HEAD);
    private static final Ui.Chapter CHAPTERS = new Ui.Chapter("hub", "Chapters", "☰", Tip.HEAD);

    /** Page numbers of the hub's parts. All 0 while the hub is still being counted. */
    record At(int start, int next, int az, int map, int waypoints) {
        static final At COUNTING = new At(0, 0, 0, 0, 0);
    }

    static List<Component> hub(JournalModule module, Player p) {
        JournalData data = module.data(p);
        Lookup look = module.lookup();
        Progress progress = new Progress(p, data);
        Wiki wiki = module.wiki(look, progress, data, p);
        Guide guide = new Guide(look, progress, wiki);

        Contents counted = contents(p, data, wiki, At.COUNTING);
        int contentsCount = counted.pages.size();
        // the quick start is one page: Start here = contentsCount + 1, What next? = + 2 (relinked below if that ever changes)
        Pages start = new Pages(contentsCount).header(Ui.header(START, true));
        guide.start(start, hubJump(contentsCount + 2, counted.groups, 0, 0));
        int startCount = start.finish().size();
        Pages next = new Pages(contentsCount + startCount).header(Ui.header(NEXT, true));
        guide.next(next);
        List<Component> nextPages = next.finish();
        int az = contentsCount + startCount + nextPages.size() + 1;
        int firstMap = az + 1;
        MapRenderer.Zoom[] zooms = MapRenderer.Zoom.values();
        int waypointPage = firstMap + zooms.length;
        At at = new At(contentsCount + 1, contentsCount + startCount + 1, az, firstMap, waypointPage);

        start = new Pages(contentsCount).header(Ui.header(START, true));
        guide.start(start, hubJump(at.next, counted.groups, at.az, at.map));
        List<Component> startPages = start.finish();
        Pages wp = new Pages(waypointPage - 1);
        waypoints(wp, p, data, true);
        List<Component> waypointPages = wp.finish();

        List<Component> all = new ArrayList<>(contents(p, data, wiki, at).pages);
        all.addAll(startPages);
        all.addAll(nextPages);
        all.addAll(azPicker(true, az - 1));
        for (int i = 0; i < zooms.length; i++)
            all.add(mapPage(module, p, data, zooms[i], firstMap + i - 1, firstMap + i + 1, true));
        all.addAll(waypointPages);
        return all;
    }

    /** Links of the quick start inside the hub: plain page turns. */
    private static Guide.Jump hubJump(int next, int[] groups, int az, int map) {
        return (text, color, where, hover) -> {
            int page = switch (where) {
                case "next" -> next;
                case "az" -> az;
                case "map" -> map;
                default -> where.startsWith("group:") ? groups[Math.min(groups.length - 1, Integer.parseInt(where.substring(6)))] : 1;
            };
            return Component.text(text, color).clickEvent(ClickEvent.changePage(Math.max(1, page)))
                    .hoverEvent(HoverEvent.showText(hover));
        };
    }

    /** Links of the quick start opened on its own (/wiki start): they reopen the right book. */
    private static Guide.Jump bookJump() {
        return (text, color, where, hover) -> {
            String cmd = switch (where) {
                case "next" -> "/wiki next";
                case "az" -> "/wiki az";
                case "map" -> "/wiki map";
                default -> "/wiki";
            };
            return Component.text(text, color).clickEvent(ClickEvent.runCommand(cmd)).hoverEvent(HoverEvent.showText(hover));
        };
    }

    /** The contents pages and the page each chapter group starts on. */
    private record Contents(List<Component> pages, int[] groups) {}

    /**
     * The contents: "Getting started" links and an index of the chapter groups on page 1, then every group of chapters
     * under its own small header. When everything fits on two pages the groups simply follow the start links.
     */
    private static Contents contents(Player p, JournalData data, Wiki wiki, At at) {
        List<List<Ui.Chapter>> grouped = new ArrayList<>();
        for (List<Ui.Chapter> g : Ui.grouped()) grouped.add(g.stream().filter(ch -> wiki.available(ch.key())).toList());
        Contents flat = layoutContents(p, data, wiki, at, grouped, null);
        if (flat.pages.size() <= 2) return flat;
        int[] guess = new int[grouped.size()];
        java.util.Arrays.fill(guess, 2);
        Contents first = layoutContents(p, data, wiki, at, grouped, guess);
        return layoutContents(p, data, wiki, at, grouped, first.groups);
    }

    /** {@code index} = page of each group for the index on page 1 (null: no index, the groups follow inline). */
    private static Contents layoutContents(Player p, JournalData data, Wiki wiki, At at, List<List<Ui.Chapter>> grouped, int[] index) {
        Pages c = new Pages(0);
        Location l = p.getLocation();
        c.line(Component.text("Wayfarer's Journal", Tip.HEAD).decorate(TextDecoration.UNDERLINED)
                .hoverEvent(HoverEvent.showText(Component.text("You stand at " + l.getBlockX() + ", " + l.getBlockZ(), Tip.WHITE)
                        .append(Component.text("\nx, z · height " + l.getBlockY(), Tip.GREY)))));
        c.line(Component.text("of " + TextWidth.fit(p.getName(), 90), Tip.MUTED));
        c.line(Ui.section("Getting started"));
        c.line(Component.text("◆ ", Ui.DIVIDER).append(hubLink("Start here", Tip.LINK, at.start, "One-page quick start: buttons and first steps")));
        c.line(Component.text("➤ ", NEXT.color()).append(hubLink("What next?", NEXT.color(), at.next, "Goals picked for your gear tier")));
        c.line(Component.text("▦ ", Ui.DIVIDER).append(hubLink("Nearby", Tip.LINK, at.map, "Map: the land right around you"))
                .append(Component.text(" · ", Tip.MUTED)).append(hubLink("Region", Tip.LINK, at.map + 1, "Map: your region")));
        c.line(Component.text("▦ ", Ui.DIVIDER).append(hubLink("Far", Tip.LINK, at.map + 2, "Map: far around you"))
                .append(Component.text(" · ", Tip.MUTED)).append(hubLink("The World", Tip.LINK, at.map + 3, "Map: everything you explored")));
        int wps = data == null ? 0 : data.waypoints.size();
        c.line(Component.text("◆ ", Ui.DIVIDER).append(hubLink("Waypoints", Tip.LINK, at.waypoints, "Your saved places: track, share, delete"))
                .append(Component.text(" " + wps, Tip.MUTED)));
        c.line(Component.text("Ⓐ ", Ui.DIVIDER).append(hubLink("A–Z index", Tip.LINK, at.az, "Every entry by its first letter")));
        List<Component> first = List.of();
        Pages body = c;
        if (index != null) {
            c.line(Ui.section("Chapters"));
            for (int g = 0; g < grouped.size(); g++) {
                Ui.Group group = Ui.GROUPS.get(g);
                String names = String.join(", ", grouped.get(g).stream().map(Ui.Chapter::title).toList());
                String num = " p" + index[g];
                String title = TextWidth.fit(group.title(), TextWidth.LINE - 14 - TextWidth.of(num));
                Tip tip = new Tip().line(Component.text(group.title(), Tip.GOLD).decorate(TextDecoration.BOLD)).wrapped(names, Tip.WHITE, "")
                        .line("Click to turn to page " + index[g], Tip.DARK);
                c.line(Component.text(group.icon() + " ", group.color())
                        .append(Component.text(title, Tip.LINK).clickEvent(ClickEvent.changePage(Math.max(1, index[g])))
                                .hoverEvent(HoverEvent.showText(tip.build())))
                        .append(Component.text(num, Tip.MUTED)));
            }
            first = c.finish();
            body = new Pages(first.size()).header(Ui.header(CHAPTERS, true));
        }
        int[] starts = new int[grouped.size()];
        for (int g = 0; g < grouped.size(); g++) {
            List<Ui.Chapter> list = grouped.get(g);
            Ui.Group group = Ui.GROUPS.get(g);
            body.keep(2 + list.size());
            if (!body.atTop()) body.blank();
            starts[g] = body.nextPage();
            if (list.isEmpty()) continue;
            body.line(Ui.section(group.title()));
            for (Ui.Chapter ch : list) {
                String count = wiki.counter(ch.key());
                String tail = count == null ? "" : " " + count;
                String title = TextWidth.fit(ch.title(), TextWidth.LINE - 14 - TextWidth.of(tail));
                Component icon = Component.text(ch.icon() + " ", ch.color());
                if (ch.key().equals("secret")) icon = icon.shadowColor(Tip.SECRET_SHADOW);
                body.line(icon.append(Ui.link(title, Tip.LINK, "chapter:" + ch.key(), "Open " + ch.title())).append(Component.text(tail, Tip.MUTED)));
            }
        }
        body.blank();
        body.line(Component.text("You stand at " + l.getBlockX() + ", " + l.getBlockZ(), Tip.MUTED)
                .hoverEvent(HoverEvent.showText(Component.text("x, z · height " + l.getBlockY(), Tip.WHITE))));
        List<Component> pages = new ArrayList<>(first);
        pages.addAll(body.finish());
        return new Contents(pages, starts);
    }

    /** A hub link that turns to {@code page} (0 while the hub is still being counted). */
    private static Component hubLink(String text, TextColor color, int page, String hover) {
        return Component.text(text, color).clickEvent(ClickEvent.changePage(Math.max(1, page)))
                .hoverEvent(HoverEvent.showText(Component.text(hover, Tip.WHITE)
                        .append(Component.text(page > 0 ? "\nPage " + page : "", Tip.DARK))));
    }

    /** The A–Z letter picker; {@code base} = pages before it in its book. */
    private static List<Component> azPicker(boolean hub, int base) {
        Pages p = new Pages(base).header(Ui.header(AZ, hub));
        p.line(Component.text("Every item, creature and place,", Tip.MUTED));
        p.line(Component.text("by its first letter.", Tip.MUTED));
        p.blank();
        String letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ";
        for (int row = 0; row * 6 < letters.length(); row++) {
            TextComponent.Builder b = Component.text().append(Component.text("  "));
            for (int i = row * 6; i < Math.min(letters.length(), row * 6 + 6); i++) {
                char ch = letters.charAt(i);
                b.append(Ui.link(String.valueOf(ch), Tip.LINK, "az:" + Character.toLowerCase(ch), "Entries starting with " + ch))
                        .append(Component.text("   "));
            }
            p.line(b.build());
        }
        p.blank();
        p.line(Component.text("Or type /wiki <name>.", Tip.MUTED));
        return p.finish();
    }

    // ------------------------------------------------------------------ topics

    /** The book for a /wiki argument (a target, a chapter name, "map", "az:x" or a search word). */
    static List<Component> topic(JournalModule module, Player p, String topic) {
        String t = topic.trim();
        String q = t.toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return hub(module, p);
        if (q.equals("map") || q.equals("maps") || q.equals("waypoints") || q.equals("wp")) return maps(module, p);
        JournalData data = module.data(p);
        Lookup look = module.lookup();
        Progress progress = new Progress(p, data);
        String stamp = module.stamp(progress);
        return module.cached(p, q, stamp, () -> {
            Wiki wiki = module.wiki(look, progress, data, p);
            Guide guide = new Guide(look, progress, wiki);
            switch (q) {
                case "next", "what next", "goals" -> { return single(NEXT, guide::next); }
                case "start", "help", "guide", "start here" -> { return single(START, pg -> guide.start(pg, bookJump())); }
                case "az", "a-z", "index" -> { return azPicker(false, 0); }
                default -> { }
            }
            if (q.startsWith("az:") && q.length() == 4) return letter(look, progress, q.charAt(3));
            if (q.startsWith("chapter:")) {
                List<Component> ch = wiki.chapter(q.substring(8));
                if (ch != null) return ch;
            }
            for (Ui.Chapter ch : Ui.CHAPTERS) {
                if (ch.key().equals(q) || ch.title().equalsIgnoreCase(q)) {
                    List<Component> pages = wiki.chapter(ch.key());
                    if (pages != null) return pages;
                }
            }
            if (q.contains(":") && !q.contains(" ")) {
                List<Component> d = new Details(look, progress, data).build(q);
                if (d != null) return d;
            }
            return search(look, progress, data, t);
        });
    }

    private interface Filler { void fill(Pages p); }

    private static List<Component> single(Ui.Chapter ch, Filler f) {
        Pages p = new Pages(0).header(Ui.header(ch));
        f.fill(p);
        return p.finish();
    }

    private static List<Component> maps(JournalModule module, Player p) {
        JournalData data = module.data(p);
        List<Component> out = new ArrayList<>();
        MapRenderer.Zoom[] zooms = MapRenderer.Zoom.values();
        for (int i = 0; i < zooms.length; i++) out.add(mapPage(module, p, data, zooms[i], Math.max(1, i), i + 2, false));
        Pages wp = new Pages(zooms.length);
        waypoints(wp, p, data, false);
        out.addAll(wp.finish());
        return out;
    }

    /** Is this entry visible by name (secrets stay hidden until found)? */
    private static boolean visible(Lookup look, Progress progress, Lookup.Entry e) {
        if (e.target().startsWith("item:")) {
            var d = look.content.items.get(e.target().substring(5));
            return d == null || !("secret".equals(d.rarity) || "immortal".equals(d.rarity)) || progress.secrets.contains(d.id);
        }
        return true;
    }

    /** All visible entries, plus caught fish, known meals and found secrets. */
    private static List<Lookup.Entry> visibleEntries(Lookup look, Progress progress) {
        List<Lookup.Entry> out = new ArrayList<>();
        for (Lookup.Entry e : look.entries) if (visible(look, progress, e)) out.add(e);
        for (var d : look.content.items.values())
            if (("secret".equals(d.rarity) || "immortal".equals(d.rarity)) && progress.secrets.contains(d.id)) out.add(new Lookup.Entry(d.name, "item:" + d.id, "secret", TextColor.color(0x000000)));
        for (String f : progress.fish) {
            var o = look.fish.get(f);
            if (o != null) out.add(new Lookup.Entry(Lookup.str(o, "name", f), "fish:" + f, "fish", look.fishColor(Lookup.str(o, "rarity", ""), true)));
        }
        for (String m : progress.meals) {
            var o = look.meals.get(m);
            if (o != null) out.add(new Lookup.Entry(Lookup.str(o, "name", m), "meal:" + m, "meals", Ui.chapter("meals").color()));
        }
        for (String s : progress.discoveries) {
            var o = look.discoveries.get(s);
            if (o != null) out.add(new Lookup.Entry(Lookup.str(o, "name", s), "secret:" + s, "secrets", Tip.HEAD));
        }
        for (var m : look.content.mythics.values()) {
            var d = look.content.items.get(m.item);
            if (d != null) out.add(new Lookup.Entry(d.name, "mythic:" + m.item, "mythics", Tip.PAGE_RARITY.get("mythic")));
        }
        out.sort(Comparator.comparing(e -> e.name().toLowerCase(Locale.ROOT)));
        return out;
    }

    private static List<Component> letter(Lookup look, Progress progress, char letter) {
        char up = Character.toUpperCase(letter);
        Pages p = new Pages(0).header(Ui.header(new Ui.Chapter("hub", "A–Z · " + up, "Ⓐ", Tip.HEAD)));
        int n = 0;
        for (Lookup.Entry e : visibleEntries(look, progress)) {
            if (e.name().isEmpty() || Character.toUpperCase(e.name().charAt(0)) != up) continue;
            p.line(entryLine(e));
            n++;
        }
        if (n == 0) p.line(Component.text("Nothing starts with " + up + " yet.", Tip.MUTED));
        return p.finish();
    }

    private static Component entryLine(Lookup.Entry e) {
        Ui.Chapter ch = Ui.chapter(e.chapter());
        String name = TextWidth.fit(e.name(), TextWidth.LINE - 14);
        Component c = Component.text(ch.icon() + " ", ch.color());
        return c.append(Ui.link(name, e.color() == null ? Tip.INK : e.color(), e.target(), ch.title() + ": " + e.name()));
    }

    private static List<Component> search(Lookup look, Progress progress, JournalData data, String query) {
        String q = query.toLowerCase(Locale.ROOT);
        List<Lookup.Entry> all = visibleEntries(look, progress);
        for (Lookup.Entry e : all) {
            if (e.name().equalsIgnoreCase(query)) {
                List<Component> d = new Details(look, progress, data).build(e.target());
                if (d != null) return d;
            }
        }
        Pages p = new Pages(0).header(Ui.header(new Ui.Chapter("hub", "Search", "⌕", Tip.HEAD)));
        p.line(Component.text("\"" + TextWidth.fit(query, 90) + "\"", Tip.INK));
        int n = 0;
        for (Lookup.Entry e : all) {
            if (!e.name().toLowerCase(Locale.ROOT).contains(q)) continue;
            if (n++ == 120) break;
            p.line(entryLine(e));
        }
        if (n == 0) {
            p.blank();
            for (String l : TextWidth.wrap("Nothing in the journal matches. Undiscovered things stay hidden until you find them.", TextWidth.LINE))
                p.line(Component.text(l, Tip.MUTED));
            p.blank();
            p.line(Ui.link("Browse the A–Z index", "az"));
        }
        return p.finish();
    }

    // ------------------------------------------------------------------ map pages

    private static Component mapPage(JournalModule module, Player p, JournalData data, MapRenderer.Zoom zoom, int prev, int next, boolean hub) {
        World world = p.getWorld();
        Location me = p.getLocation();
        MapRenderer.View view = MapRenderer.view(zoom, me.getX(), me.getZ(), world);
        Component body = module.renderer().render(world, zoom, view, module.exploredFor(p), markers(module, p, data, world));

        TextComponent.Builder b = Component.text();
        b.append(Component.text("◀ ", Tip.LINK).clickEvent(ClickEvent.changePage(prev))
                .hoverEvent(HoverEvent.showText(Component.text("Previous page", Tip.WHITE))));
        String span = zoom == MapRenderer.Zoom.WORLD ? (int) Math.min(world.getWorldBorder().getSize(), 20_000) + " blocks" : zoom.span + " blocks";
        Component title = Component.text(zoom.title, Tip.HEAD).decorate(TextDecoration.BOLD)
                .hoverEvent(HoverEvent.showText(Component.text(zoom.title + " · " + span + " across", Tip.WHITE)));
        b.append(title);
        // the span only shows when the whole bar still fits on one line (else it lives in the title's hover)
        String note = " · " + span + " ";
        int width = TextWidth.of("◀ ▶") + TextWidth.of(zoom.title, true);
        b.append(Component.text(width + TextWidth.of(note) <= TextWidth.LINE ? note : " ", Tip.MUTED));
        b.append(Component.text("▶", Tip.LINK).clickEvent(ClickEvent.changePage(next))
                .hoverEvent(HoverEvent.showText(Component.text("Next page", Tip.WHITE))));
        b.append(Component.newline());
        b.append(body);
        b.append(Component.newline());
        b.append(Ui.nav(hub, 1, 1, 1));
        b.append(Component.text(" · ", Tip.MUTED));
        b.append(Component.text("Legend", Tip.LINK).hoverEvent(HoverEvent.showText(legend(zoom, me))));
        return b.build();
    }

    private static Component legend(MapRenderer.Zoom zoom, Location me) {
        Tip t = new Tip().line(Component.text("Map legend", Tip.GOLD).decorate(TextDecoration.BOLD));
        t.line(Component.text("You stand at " + me.getBlockX() + ", " + me.getBlockZ(), Tip.WHITE));
        t.line(Component.text("▲ ", TextColor.color(0xE03030)).append(Component.text("You", Tip.WHITE)));
        t.line(Component.text("▲ ", TextColor.color(0x3C78FF)).append(Component.text("Teammates", Tip.WHITE)));
        t.line(Component.text("◆ ", Tip.GOLD).append(Component.text("Waypoints (the tracked one stays on the edge)", Tip.WHITE)));
        t.line(Component.text("✝ ", TextColor.color(0xF2EEE4)).append(Component.text("Your corpse", Tip.WHITE)));
        t.line(Component.text("■ ", TextColor.color(0xF2C12E)).append(Component.text("Structures you found", Tip.WHITE)));
        t.line(Component.text("■ ", TextColor.color(0xC0302A)).append(Component.text("Boss arenas", Tip.WHITE)));
        t.line(Component.text("■ ", TextColor.color(MapColors.UNEXPLORED)).append(Component.text("Not explored yet", Tip.WHITE)));
        t.line(Component.text("■ ", TextColor.color(MapColors.BORDER)).append(Component.text("World border", Tip.WHITE)));
        t.blank().line("Hover the map for coordinates and biome.", Tip.GREY).line("Click it to drop a waypoint there.", Tip.GREY);
        if (zoom == MapRenderer.Zoom.WORLD) t.line("Only places you have explored are drawn.", Tip.GREY);
        t.line("/map share on: share explored land with your team.", Tip.DARK);
        return t.build();
    }

    private static List<MapRenderer.Marker> markers(JournalModule module, Player p, JournalData data, World world) {
        List<MapRenderer.Marker> out = new ArrayList<>();
        String wn = world.getName();
        Lookup look = module.lookup();
        List<JournalData> sources = new ArrayList<>();
        if (data != null) sources.add(data);
        if (module.sharing(p)) for (Player mate : Hooks.teammates(p)) {
            JournalData d = module.data(mate);
            if (d != null && module.sharing(mate)) sources.add(d);
        }
        java.util.Set<String> drawn = new java.util.HashSet<>();
        for (JournalData d : sources) {
            for (Map.Entry<String, JournalData.Spot> s : d.structures.entrySet()) {
                JournalData.Spot at = s.getValue();
                if (at == null || !wn.equals(at.world) || !drawn.add(s.getKey())) continue;
                boolean arena = look.arenaBoss.containsKey(s.getKey());
                out.add(new MapRenderer.Marker(at.x, at.z, arena ? 0xC0302A : 0xF2C12E, MapRenderer.Shape.SQUARE, 0,
                        (arena ? "⚔ " : "⌂ ") + look.structureName(s.getKey()), false));
            }
        }
        if (data != null) {
            for (JournalData.Waypoint w : data.waypoints) {
                if (!wn.equals(w.world)) continue;
                boolean tracked = w.name.equalsIgnoreCase(data.tracked == null ? "" : data.tracked);
                out.add(new MapRenderer.Marker(w.x, w.z, w.rgb(), MapRenderer.Shape.DIAMOND, 0, (tracked ? "➤ " : "◆ ") + w.name, tracked));
            }
        }
        Location corpse = Hooks.corpseLocation(p.getUniqueId());
        if (corpse != null && corpse.getWorld() == world)
            out.add(new MapRenderer.Marker(corpse.getX(), corpse.getZ(), 0xF2EEE4, MapRenderer.Shape.CROSS, 0, "✝ Your corpse", true));
        for (Player mate : Hooks.teammates(p)) {
            if (mate.getWorld() != world) continue;
            Location l = mate.getLocation();
            out.add(new MapRenderer.Marker(l.getX(), l.getZ(), 0x3C78FF, MapRenderer.Shape.SMALL_ARROW, l.getYaw(), "▲ " + mate.getName(), true));
        }
        Location me = p.getLocation();
        out.add(new MapRenderer.Marker(me.getX(), me.getZ(), 0xE03030, MapRenderer.Shape.ARROW, me.getYaw(), "▲ You", true));
        return out;
    }

    // ------------------------------------------------------------------ waypoints

    private static void waypoints(Pages pages, Player p, JournalData data, boolean hub) {
        pages.header(Ui.header(WAYPOINTS, hub));
        List<JournalData.Waypoint> list = data == null ? List.of() : new ArrayList<>(data.waypoints);
        if (list.isEmpty()) {
            for (String l : TextWidth.wrap("No waypoints yet. Click a spot on a map page, or type /wp add <name>.", TextWidth.LINE))
                pages.line(Component.text(l, Tip.MUTED));
            return;
        }
        Location me = p.getLocation();
        list = new ArrayList<>(list);
        list.sort(Comparator.comparingDouble(w -> distance(me, w)));
        pages.line(Component.text("Click a name to track it.", Tip.MUTED));
        int shown = 0;
        for (JournalData.Waypoint w : list) {
            if (shown == WAYPOINTS_PER_PAGE * MAX_WAYPOINT_PAGES) {
                pages.line(Component.text("… and " + (list.size() - shown) + " more: /wp list", Tip.MUTED));
                break;
            }
            shown++;
            pages.keep(2);
            boolean tracked = w.name.equalsIgnoreCase(data.tracked == null ? "" : data.tracked);
            String where = where(me, w);
            String name = TextWidth.fit(w.name, TextWidth.LINE - 12 - TextWidth.of(" " + where));
            String quoted = quote(w.name);
            Component line = Component.text(tracked ? "➤ " : "◆ ", TextColor.color(w.rgb()))
                    .append(Component.text(name, tracked ? Tip.DONE : Tip.INK)
                            .hoverEvent(HoverEvent.showText(Component.text(tracked ? "Stop tracking" : "Track " + w.name, Tip.WHITE)
                                    .append(Component.text("\n" + (int) w.x + ", " + (int) w.y + ", " + (int) w.z
                                            + (w.from != null ? "\nShared by " + w.from : ""), Tip.GREY))))
                            .clickEvent(ClickEvent.runCommand(tracked ? "/wp track off" : "/wp track " + quoted)))
                    .append(Component.text(" " + where, Tip.MUTED));
            pages.line(line);
            Component actions = Component.text("   ")
                    .append(Component.text("[Share]", Tip.LINK).clickEvent(ClickEvent.runCommand("/wp share team " + quoted))
                            .hoverEvent(HoverEvent.showText(Component.text("Give this waypoint to your team", Tip.WHITE))))
                    .append(Component.text(" "))
                    .append(Component.text("[Delete]", TextColor.color(0x9A2A1A)).clickEvent(ClickEvent.runCommand("/wp remove " + quoted))
                            .hoverEvent(HoverEvent.showText(Component.text("Delete " + w.name, Tip.WHITE))));
            pages.line(actions);
        }
    }

    static String quote(String name) {
        return name.matches("[A-Za-z0-9_.+-]+") ? name : "\"" + name.replace("\\", "").replace("\"", "") + "\"";
    }

    private static double distance(Location me, JournalData.Waypoint w) {
        if (!me.getWorld().getName().equals(w.world)) return Double.MAX_VALUE;
        double dx = w.x - me.getX(), dz = w.z - me.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    /** "312m NE", or the dimension when the waypoint is in another world. */
    static String where(Location me, JournalData.Waypoint w) {
        if (!me.getWorld().getName().equals(w.world)) {
            World other = Bukkit.getWorld(w.world);
            return other == null ? "(" + w.world + ")" : switch (other.getEnvironment()) {
                case NETHER -> "· Nether";
                case THE_END -> "· End";
                default -> "· Overworld";
            };
        }
        double dx = w.x - me.getX(), dz = w.z - me.getZ();
        return (int) Math.sqrt(dx * dx + dz * dz) + "m " + compass(dx, dz);
    }

    static String compass(double dx, double dz) {
        double angle = Math.toDegrees(Math.atan2(dx, -dz));
        String[] dirs = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return dirs[(int) Math.floorMod(Math.round(angle / 45.0), 8)];
    }
}
