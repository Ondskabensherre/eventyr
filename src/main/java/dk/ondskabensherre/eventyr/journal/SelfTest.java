package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.advancement.AdvancementProgress;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * /wiki selftest: builds every book of the journal (the hub, every chapter, every entry, the A–Z letters and the maps)
 * for one player without opening any of them, and checks each one: nothing throws, no page holds more than
 * {@link Pages#LINES} rows, a book stays within 100 pages, every page turn lands on a page that exists and every
 * "/wiki kind:id" link opens a real entry. With nobody online it builds for a dummy wayfarer with no progress. Logs one line per failure and an {@code EVENTYR-WIKITEST summary}.
 */
final class SelfTest {

    private static final String TAG = "EVENTYR-WIKITEST";
    private static final int MAX_PAGES = 100;

    private final JournalModule module;
    private final Player p;
    private final Logger log;
    private final Map<String, Boolean> resolved = new HashMap<>();
    private final List<String> failures = new ArrayList<>();
    private int books, pages;

    private SelfTest(JournalModule module, Player p, Logger log) {
        this.module = module;
        this.p = p;
        this.log = log;
    }

    /** Writes a few representative books as Adventure JSON (one file per book, one page per line) for previews. */
    static String export(JournalModule module, Player p, java.nio.file.Path dir) {
        Player who = p != null ? p : dummy();
        try {
            java.nio.file.Files.createDirectories(dir);
            Lookup look = module.lookup();
            List<String> topics = new java.util.ArrayList<>(List.of("", "start", "next", "chapter:weapons", "chapter:bosses"));
            var items = look.content.items;
            for (String id : List.of("tempestrend", "astraeons_verdict", "poseidons_wrath", "celestial_convergence"))
                if (items.containsKey(id)) topics.add(look.targetOf(items.get(id)));
            topics.add("boss:astraeon");
            int n = 0;
            var ser = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson();
            for (String t : topics) {
                List<Component> book;
                try {
                    book = t.isEmpty() ? JournalBook.hub(module, who) : JournalBook.topic(module, who, t);
                } catch (RuntimeException e) {
                    continue;
                }
                StringBuilder sb = new StringBuilder();
                for (Component c : book) sb.append(ser.serialize(c)).append((char) 10);
                java.nio.file.Files.writeString(dir.resolve((t.isEmpty() ? "hub" : t.replace(':', '_')) + ".jsonl"), sb.toString());
                n++;
            }
            return "Exported " + n + " books to " + dir;
        } catch (java.io.IOException e) {
            return "Export failed: " + e.getMessage();
        } finally {
            if (p == null) module.forgetBooks(who.getUniqueId());
        }
    }

    /** Runs the test for {@code p} (null: a dummy wayfarer with no progress, standing at the world spawn). */
    static String run(JournalModule module, Player p, Logger log) {
        if (p != null) return new SelfTest(module, p, log).all();
        Player dummy = dummy();
        try {
            return new SelfTest(module, dummy, log).all();
        } finally {
            module.forgetBooks(dummy.getUniqueId());
        }
    }

    private static final UUID DUMMY = new UUID(0x5EAF0000L, 0x77494B49L);

    /**
     * A stand-in player for when nobody is online: a name, a place (the first world's spawn), an empty inventory and
     * an empty data container; everything else answers with a harmless default.
     */
    private static Player dummy() {
        World world = Bukkit.getWorlds().getFirst();
        Location at = world.getSpawnLocation();
        PersistentDataContainer pdc = new ItemStack(Material.PAPER).getItemMeta().getPersistentDataContainer();
        return (Player) stub(Player.class, (proxy, m, args) -> switch (m.getName()) {
            case "getName", "getPlayerListName" -> "WikiTest";
            case "getUniqueId" -> DUMMY;
            case "getLocation" -> at.clone();
            case "getWorld" -> world;
            case "getPersistentDataContainer" -> pdc;
            case "getInventory" -> stub(PlayerInventory.class, (pr, im, ia) -> switch (im.getName()) {
                case "getContents", "getStorageContents", "getArmorContents", "getExtraContents" -> new ItemStack[0];
                default -> fallback(im);
            });
            case "getAdvancementProgress" -> stub(AdvancementProgress.class, (pr, im, ia) -> fallback(im));
            case "toString" -> "WikiTest(dummy)";
            case "hashCode" -> DUMMY.hashCode();
            case "equals" -> proxy == args[0];
            default -> fallback(m);
        });
    }

    private static Object stub(Class<?> type, InvocationHandler h) {
        return Proxy.newProxyInstance(SelfTest.class.getClassLoader(), new Class<?>[]{type}, h);
    }

    private static Object fallback(Method m) {
        Class<?> r = m.getReturnType();
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == long.class) return 0L;
        if (r == double.class) return 0.0;
        if (r == float.class) return 0f;
        if (r == short.class) return (short) 0;
        if (r == byte.class) return (byte) 0;
        if (r == char.class) return (char) 0;
        if (r == String.class) return "";
        if (r.isArray()) return java.lang.reflect.Array.newInstance(r.getComponentType(), 0);
        if (r == List.class || r == java.util.Collection.class) return List.of();
        if (r == Set.class) return Set.of();
        return null;
    }

    private String all() {
        long t0 = System.nanoTime();
        Lookup look = module.lookup();
        Set<String> topics = new LinkedHashSet<>(List.of("", "start", "next", "az", "map"));
        for (char c = 'a'; c <= 'z'; c++) topics.add("az:" + c);
        for (Ui.Chapter ch : Ui.CHAPTERS) topics.add("chapter:" + ch.key());
        for (Lookup.Entry e : look.entries) if (e.target() != null) topics.add(e.target());
        for (var d : look.content.items.values()) topics.add(look.targetOf(d));
        for (String id : look.content.mythics.keySet()) topics.add("mythic:" + id);
        add(topics, "fish:", look.fish.keySet());
        add(topics, "meal:", look.meals.keySet());
        add(topics, "secret:", look.discoveries.keySet());
        add(topics, "rod:", look.rods.keySet());
        add(topics, "bait:", look.baits.keySet());
        add(topics, "gear:", look.gear.keySet());
        add(topics, "wboss:", look.worldBosses.keySet());
        add(topics, "ench:", look.enchants.keySet());
        add(topics, "pack:", look.packs.keySet());
        add(topics, "upgrade:", look.upgrades.keySet());
        add(topics, "boss:", look.bosses.keySet());
        add(topics, "mob:", look.mobs.keySet());
        add(topics, "structure:", look.structures.keySet());
        add(topics, "quest:", look.quests.keySet());
        int ok = 0;
        for (String t : topics) if (check(t)) ok++;
        String summary = TAG + " summary: " + ok + "/" + topics.size() + " ok (" + pages + " pages in " + books + " books, "
                + (System.nanoTime() - t0) / 1_000_000 + " ms, for " + p.getName() + ")";
        log.info(summary);
        return summary;
    }

    private static void add(Set<String> topics, String prefix, Set<String> ids) {
        for (String id : ids) topics.add(prefix + id);
    }

    /** Builds one book and checks every page of it. */
    private boolean check(String topic) {
        String name = topic.isEmpty() ? "hub" : topic;
        List<Component> book;
        try {
            book = topic.isEmpty() ? JournalBook.hub(module, p) : JournalBook.topic(module, p, topic);
            if (topic.contains(":") && !topic.startsWith("az:") && !opens(topic)) return fail(name, "no entry or chapter for this target");
        } catch (RuntimeException e) {
            log.warning(TAG + " FAIL " + name + ": " + e);
            failures.add(name);
            return false;
        }
        books++;
        pages += book.size();
        if (book.isEmpty()) return fail(name, "the book has no pages");
        if (book.size() > MAX_PAGES) return fail(name, book.size() + " pages (max " + MAX_PAGES + ")");
        boolean good = true;
        for (int i = 0; i < book.size(); i++) {
            Component page = book.get(i);
            try {
                int rows = rows(page);
                if (rows > Pages.LINES) good = fail(name, "page " + (i + 1) + " has " + rows + " rows (max " + Pages.LINES + ")");
                List<Integer> turns = new ArrayList<>();
                List<String> links = new ArrayList<>();
                clicks(page, turns, links);
                for (int to : turns)
                    if (to < 1 || to > book.size()) good = fail(name, "page " + (i + 1) + " turns to page " + to + " of " + book.size());
                for (String l : links)
                    if (!opens(l)) good = fail(name, "page " + (i + 1) + " links to /wiki " + l + ", which opens nothing");
            } catch (RuntimeException e) {
                good = fail(name, "page " + (i + 1) + ": " + e);
            }
        }
        return good;
    }

    private boolean fail(String name, String why) {
        log.warning(TAG + " FAIL " + name + ": " + why);
        failures.add(name);
        return false;
    }

    /** True if "/wiki target" opens a real chapter or entry (plain words are searches and always open something). */
    private boolean opens(String target) {
        String q = target.trim().toLowerCase(java.util.Locale.ROOT);
        if (!q.contains(":") || q.contains(" ") || q.startsWith("az:")) return true;
        return resolved.computeIfAbsent(q, k -> {
            JournalData data = module.data(p);
            Lookup look = module.lookup();
            Progress progress = new Progress(p, data);
            if (k.startsWith("chapter:")) return module.wiki(look, progress, data, p).chapter(k.substring(8)) != null;
            return new Details(look, progress, data).build(k) != null;
        });
    }

    // ------------------------------------------------------------------ measuring

    /** Rows the page takes: every line (split at newlines) measured like {@link Pages} does. */
    static int rows(Component page) {
        List<Integer> widths = new ArrayList<>();
        widths.add(0);
        walk(page, false, true, widths);
        int rows = 0;
        for (int w : widths) rows += Pages.rows(w);
        return rows;
    }

    private static void walk(Component c, boolean boldParent, boolean defaultFont, List<Integer> widths) {
        TextDecoration.State st = c.decoration(TextDecoration.BOLD);
        boolean bold = st == TextDecoration.State.TRUE || (st == TextDecoration.State.NOT_SET && boldParent);
        Key font = c.font();
        boolean def = font == null ? defaultFont : font.equals(Key.key("minecraft", "default"));
        if (c instanceof TextComponent t) {
            String[] parts = t.content().split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) widths.add(0);
                if (def) widths.set(widths.size() - 1, widths.getLast() + TextWidth.of(parts[i], bold));
            }
        } else if (c instanceof TranslatableComponent && def) {
            widths.set(widths.size() - 1, widths.getLast() + 70);
        }
        for (Component child : c.children()) walk(child, bold, def, widths);
    }

    /** Every page turn and every /wiki link on the page. */
    private static void clicks(Component c, List<Integer> turns, List<String> links) {
        ClickEvent<?> e = c.clickEvent();
        if (e != null) {
            if (e.payload() instanceof ClickEvent.Payload.Int i) turns.add(i.integer());
            else if (e.payload() instanceof ClickEvent.Payload.Text t && t.value().startsWith("/wiki ")) links.add(t.value().substring(6));
        }
        for (Component child : c.children()) clicks(child, turns, links);
    }
}
