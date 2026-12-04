package dk.ondskabensherre.eventyr.trophy;

import dk.ondskabensherre.eventyr.item.ItemModule;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pose;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The nineteen exhibits of the Hall and the entities that show them: per alcove a full-body statue of the record
 * holder (a Mannequin with their real skin, a fitting pose and the record's tool in hand) on the plinth, a floating
 * board with the record and the top five, a title over the arch, the heads of #2..#5 on four pedestals and, for a
 * few records, a trophy item floating under the keystone. Everything is non-persistent and lives only while the
 * Hall's world is loaded; {@link #refresh} re-renders text every two seconds and only touches what changed.
 */
final class Exhibits {

    /** Who stands on a plinth or a pedestal. */
    record Holder(UUID id, String name) {}

    /** What one exhibit shows right now. */
    record View(String title, String subtitle, List<Component> lines, Holder statue, String statueCaption, List<Holder> heads) {}

    interface Source {
        View render(Ledger l, int page);
    }

    /** Statue dressing: hands, head, chest and pose; items are display-only templates (never handed out). */
    record Dress(Supplier<ItemStack> main, Supplier<ItemStack> off, Supplier<ItemStack> head, Supplier<ItemStack> chest, Pose pose) {}

    record Spec(String id, int side, int bay, String title, String color, Source source, Dress dress, Supplier<ItemStack> trophy, boolean spin) {}

    // ------------------------------------------------------------------ the exhibits

    static List<Spec> specs() {
        List<Spec> out = new ArrayList<>();
        // west wing (left as you walk in): bosses, gods and arenas
        out.add(new Spec("boss_speed", -1, 0, "Fastest Boss Kills", "#E8B04A", Exhibits::bossSpeed,
                dress(v(Material.NETHERITE_SWORD), v(Material.SHIELD), null, null, Pose.STANDING), null, false));
        out.add(ranked(-1, 1, Cat.BOSS_KILLS, "every boss kill, any boss", dress(v(Material.NETHERITE_AXE), null, null, null, Pose.STANDING), null));
        out.add(ranked(-1, 2, Cat.WB_KILLS, "world bosses brought down", dress(v(Material.NETHERITE_SWORD), v(Material.TOTEM_OF_UNDYING), null, null, Pose.STANDING), null));
        out.add(ranked(-1, 3, Cat.WB_DAMAGE, "the hardest single fight", dress(v(Material.MACE), null, null, null, Pose.STANDING), null));
        out.add(new Spec("hydra", -1, 4, "The Hydra", Cat.HYDRA_KILLS.color, Exhibits::hydra,
                dress(v(Material.TRIDENT), null, null, null, Pose.STANDING), v(Material.DRAGON_HEAD), false));
        out.add(new Spec("gods", -1, 5, "The Pantheon", Cat.GODS.color, Exhibits::gods,
                dress(eventyr("fallen_mjolnir", Material.NETHERITE_AXE), null, null, null, Pose.STANDING),
                eventyr("fallen_mjolnir", Material.NETHERITE_AXE), false));
        out.add(new Spec("last_player", -1, 6, "The Last Player", Cat.LAST_PLAYER.color, Exhibits::lastPlayer,
                dress(eventyr("last_player_grass", Material.GRASS_BLOCK), null, null, null, Pose.STANDING),
                eventyr("last_player_grass", Material.GRASS_BLOCK), true));
        out.add(ranked(-1, 7, Cat.COLOSSEUM, "highest wave survived", dress(v(Material.GOLDEN_SWORD), v(Material.SHIELD), v(Material.GOLDEN_HELMET), null, Pose.STANDING), null));
        out.add(new Spec("duels", -1, 8, "The Duel Ladder", Cat.DUEL_POINTS.color, Exhibits::duels,
                dress(v(Material.NETHERITE_SWORD), v(Material.NETHERITE_SWORD), null, null, Pose.STANDING), null, false));
        // east wing: the wide world
        out.add(new Spec("fish_big", 1, 0, "Biggest Catch", Cat.FISH_BIG.color, Exhibits::fishBig,
                dress(v(Material.FISHING_ROD), v(Material.TROPICAL_FISH), null, null, Pose.STANDING), v(Material.TROPICAL_FISH), false));
        out.add(ranked(1, 1, Cat.FISH_COUNT, "every fish landed", dress(v(Material.FISHING_ROD), v(Material.COD_BUCKET), null, null, Pose.STANDING), null));
        out.add(ranked(1, 2, Cat.FLIGHT, "one flight, wing or wind", dress(v(Material.FIREWORK_ROCKET), null, null, v(Material.ELYTRA), Pose.FALL_FLYING), null));
        out.add(ranked(1, 3, Cat.DEEPEST, "lowest block mined in the overworld", dress(v(Material.NETHERITE_PICKAXE), v(Material.LANTERN), null, null, Pose.SNEAKING), null));
        out.add(ranked(1, 4, Cat.BLOCKS, "blocks broken by hand", dress(v(Material.DIAMOND_PICKAXE), null, null, null, Pose.STANDING), null));
        out.add(ranked(1, 5, Cat.MOBS, "monsters and beasts defeated", dress(v(Material.CROSSBOW), null, null, null, Pose.STANDING), null));
        out.add(ranked(1, 6, Cat.SHADOWS, "creatures bound to the shadow army", dress(v(Material.SOUL_LANTERN), null, v(Material.WITHER_SKELETON_SKULL), null, Pose.STANDING), null));
        out.add(ranked(1, 7, Cat.PLAYTIME, "hours spent in Eventyr", dress(v(Material.CLOCK), v(Material.COMPASS), null, null, Pose.STANDING), null));
        out.add(ranked(1, 8, Cat.DEATHS, "a monument to persistence", dress(v(Material.POPPY), null, null, null, Pose.SLEEPING), null));
        // the apse
        out.add(new Spec("firsts", 0, -1, "Hall of Firsts", Cat.FIRSTS.color, Exhibits::firsts,
                dress(v(Material.NETHERITE_SWORD), null, v(Material.GOLDEN_HELMET), null, Pose.STANDING),
                eventyr("hall_laurel", Material.GOLDEN_HELMET), true));
        return out;
    }

    private static Spec ranked(int side, int bay, Cat c, String subtitle, Dress d, Supplier<ItemStack> trophy) {
        return new Spec(c.id, side, bay, c.label, c.color, (l, page) -> rankedView(l, c, subtitle), d, trophy, false);
    }

    private static Dress dress(Supplier<ItemStack> main, Supplier<ItemStack> off, Supplier<ItemStack> head, Supplier<ItemStack> chest, Pose pose) {
        return new Dress(main, off, head, chest, pose);
    }

    private static Supplier<ItemStack> v(Material m) {
        return () -> new ItemStack(m);
    }

    /** An Eventyr item's look (template only: no serials, no mythic issue), or a vanilla stand-in. */
    private static Supplier<ItemStack> eventyr(String id, Material fallback) {
        return () -> {
            try {
                ItemModule im = ItemModule.get();
                ItemStack s = im == null ? null : im.template(id, 1);
                if (s != null) return s;
            } catch (Throwable ignored) { }
            return new ItemStack(fallback);
        };
    }

    // ------------------------------------------------------------------ renderers

    private static final TextColor GOLD = TextColor.color(0xFFD34D);
    private static final TextColor DIM = TextColor.color(0xA8A29A);
    private static final TextColor NAME = TextColor.color(0xF4F1EA);

    private static Component rank(int i, String name, String value, String extra) {
        TextColor medal = switch (i) {
            case 1 -> GOLD;
            case 2 -> TextColor.color(0xD9D9E3);
            case 3 -> TextColor.color(0xD08A4E);
            default -> DIM;
        };
        Component c = Component.text("#" + i + " ", medal).decoration(TextDecoration.BOLD, i == 1)
                .append(Component.text(name, NAME).decoration(TextDecoration.BOLD, i == 1))
                .append(Component.text("  " + value, i == 1 ? GOLD : DIM));
        if (extra != null && !extra.isBlank()) c = c.append(Component.text("  " + extra, TextColor.color(0x8F8A80)).decorate(TextDecoration.ITALIC));
        return c;
    }

    private static Component empty(String what) {
        return Component.text(what, DIM).decorate(TextDecoration.ITALIC);
    }

    private static List<Holder> heads(List<Ledger.Row> rows, int from) {
        List<Holder> out = new ArrayList<>();
        for (int i = from; i < rows.size() && out.size() < 4; i++) out.add(new Holder(rows.get(i).id(), rows.get(i).e().n));
        return out;
    }

    private static Holder holder(List<Ledger.Row> rows) {
        return rows.isEmpty() ? null : new Holder(rows.get(0).id(), rows.get(0).e().n);
    }

    static View rankedView(Ledger l, Cat c, String subtitle) {
        List<Ledger.Row> rows = l.top(c.id, c.kind, 5, false);
        List<Component> lines = new ArrayList<>();
        if (rows.isEmpty()) lines.add(empty("Unclaimed. Be the first."));
        for (int i = 0; i < rows.size(); i++) {
            Ledger.Entry e = rows.get(i).e();
            String extra = c == Cat.FISH_BIG || c == Cat.FLIGHT || c == Cat.WB_DAMAGE ? e.x : null;
            lines.add(rank(i + 1, e.n, c.format(e.v), extra));
        }
        weekly(l, c, lines);
        Holder h = holder(rows);
        return new View(c.label, subtitle, lines, h, h == null ? null : c.format(rows.get(0).e().v), heads(rows, 1));
    }

    /** "This week" leader and the crown from last week, for categories that crown a weekly champion. */
    private static void weekly(Ledger l, Cat c, List<Component> lines) {
        if (c.weekly == null) return;
        lines.add(Component.empty());
        List<Ledger.Row> week = l.top(c.id, c.kind, 1, true);
        lines.add(Component.text("This week: ", DIM).append(week.isEmpty() ? empty("nobody yet")
                : Component.text(week.get(0).e().n + "  " + c.format(week.get(0).e().v), NAME)));
        String champ = l.champions().get(c.id);
        if (champ != null) {
            Ledger.Entry e;
            try { e = l.get(c.id, UUID.fromString(champ)); } catch (IllegalArgumentException ex) { e = null; }
            if (e != null) lines.add(Component.text("Crowned " + c.weekly + ": ", DIM).append(Component.text(e.n, GOLD)));
        }
    }

    private static View bossSpeed(Ledger l, int page) {
        Map<String, List<String>> byBoss = new LinkedHashMap<>();
        for (String k : l.keys("boss_time:")) {
            String[] p = k.split(":");
            if (p.length == 3) byBoss.computeIfAbsent(p[1], x -> new ArrayList<>()).add(k);
        }
        // the statue: whoever holds the most per-boss time records
        Map<UUID, Integer> held = new HashMap<>();
        Map<UUID, String> names = new HashMap<>();
        for (List<String> keys : byBoss.values()) for (String k : keys) {
            for (Ledger.Row r : l.top(k, Ledger.Kind.MIN, 1, false)) {
                held.merge(r.id(), 1, Integer::sum);
                names.put(r.id(), r.e().n);
            }
        }
        List<Map.Entry<UUID, Integer>> kings = new ArrayList<>(held.entrySet());
        kings.sort((a, b) -> b.getValue() - a.getValue());
        List<Component> lines = new ArrayList<>();
        if (byBoss.isEmpty()) {
            lines.add(empty("No timed boss kill yet."));
            lines.add(empty("Every party size has its own record."));
            return new View("Fastest Boss Kills", "per boss and party size", lines, null, null, List.of());
        }
        List<String> bosses = new ArrayList<>(byBoss.keySet());
        bosses.sort(String::compareTo);
        String boss = bosses.get(Math.floorMod(page, bosses.size()));
        String bossName = null;
        for (int b = 1; b <= 4; b++) {
            List<Ledger.Row> r = l.top("boss_time:" + boss + ":" + b, Ledger.Kind.MIN, 1, false);
            if (r.isEmpty()) {
                lines.add(Component.text(Records.bucketName(b) + "  ", DIM).append(empty("open")));
                continue;
            }
            Ledger.Entry e = r.get(0).e();
            String[] x = e.x == null ? new String[]{boss, e.n} : e.x.split("\\|", 2);
            bossName = x[0];
            lines.add(Component.text(Records.bucketName(b) + "  ", DIM).append(Component.text(Cat.time(e.v), GOLD))
                    .append(Component.text("  " + (x.length > 1 ? x[1] : e.n), NAME)));
        }
        lines.add(0, Component.text(bossName == null ? Records.pretty(boss) : bossName, NAME).decorate(TextDecoration.BOLD));
        lines.add(Component.text("(" + (Math.floorMod(page, bosses.size()) + 1) + "/" + bosses.size() + ")", DIM));
        Holder statue = kings.isEmpty() ? null : new Holder(kings.get(0).getKey(), names.get(kings.get(0).getKey()));
        List<Holder> hs = new ArrayList<>();
        for (int i = 1; i < kings.size() && hs.size() < 4; i++) hs.add(new Holder(kings.get(i).getKey(), names.get(kings.get(i).getKey())));
        return new View("Fastest Boss Kills", "per boss and party size", lines, statue,
                statue == null ? null : kings.get(0).getValue() + " records", hs);
    }

    private static View hydra(Ledger l, int page) {
        List<Component> lines = new ArrayList<>();
        List<Ledger.Row> fast = l.top(Cat.HYDRA_TIME.id, Cat.HYDRA_TIME.kind, 3, false);
        List<Ledger.Row> kills = l.top(Cat.HYDRA_KILLS.id, Cat.HYDRA_KILLS.kind, 5, false);
        lines.add(Component.text("Fastest", DIM).decorate(TextDecoration.BOLD));
        if (fast.isEmpty()) lines.add(empty("No Hydra has fallen yet."));
        for (int i = 0; i < fast.size(); i++) lines.add(rank(i + 1, fast.get(i).e().n, Cat.time(fast.get(i).e().v), fast.get(i).e().x));
        lines.add(Component.empty());
        lines.add(Component.text("Most Hydras slain", DIM).decorate(TextDecoration.BOLD));
        for (int i = 0; i < Math.min(3, kills.size()); i++) lines.add(rank(i + 1, kills.get(i).e().n, Cat.HYDRA_KILLS.format(kills.get(i).e().v), null));
        weekly(l, Cat.HYDRA_KILLS, lines);
        Holder statue = fast.isEmpty() ? holder(kills) : holder(fast);
        String cap = !fast.isEmpty() ? Cat.time(fast.get(0).e().v) : kills.isEmpty() ? null : Cat.HYDRA_KILLS.format(kills.get(0).e().v) + " Hydras";
        List<Holder> hs = new ArrayList<>();
        for (Ledger.Row r : kills) if (statue == null || !r.id().equals(statue.id())) if (hs.size() < 4) hs.add(new Holder(r.id(), r.e().n));
        return new View("The Hydra", "fastest kill and most kills", lines, statue, cap, hs);
    }

    private static final String[][] GODS = {{"hel", "Hel"}, {"thor", "Thor"}, {"poseidon", "Poseidon"}, {"anubis", "Anubis"},
            {"zeus", "Zeus"}, {"ra", "Ra"}, {"steve", "Steve"}};

    private static View gods(Ledger l, int page) {
        List<Component> lines = new ArrayList<>();
        List<Holder> firsts = new ArrayList<>();
        for (String[] g : GODS) {
            Ledger.Entry e = l.firsts().get("god:" + g[0]);
            lines.add(Component.text(g[1] + "  ", NAME).append(e == null ? empty("undefeated")
                    : Component.text("first: " + e.n, GOLD)));
            UUID u = e == null ? null : Ledger.firstHolder(e);
            if (u != null && firsts.stream().noneMatch(h -> h.id().equals(u))) firsts.add(new Holder(u, e.n));
        }
        List<Ledger.Row> most = l.top(Cat.GODS.id, Cat.GODS.kind, 3, false);
        lines.add(Component.empty());
        for (int i = 0; i < most.size(); i++) lines.add(rank(i + 1, most.get(i).e().n, Cat.GODS.format(most.get(i).e().v) + " clears", null));
        Holder statue = holder(most);
        List<Holder> hs = new ArrayList<>();
        for (Holder h : firsts) if ((statue == null || !h.id().equals(statue.id())) && hs.size() < 4) hs.add(h);
        return new View("The Pantheon", "first to fell each god", lines, statue,
                statue == null ? null : Cat.GODS.format(most.get(0).e().v) + " god clears", hs);
    }

    private static View lastPlayer(Ledger l, int page) {
        List<Ledger.Row> rows = l.top(Cat.LAST_PLAYER.id, Cat.LAST_PLAYER.kind, 12, false);
        List<Component> lines = new ArrayList<>();
        if (rows.isEmpty()) {
            lines.add(empty("Steve has not been only Steve again."));
            lines.add(empty("Defeat him in the Pantheon to stand here."));
        }
        SimpleDateFormat f = new SimpleDateFormat("d MMM yyyy");
        for (int i = 0; i < rows.size(); i++) {
            Ledger.Entry e = rows.get(i).e();
            String when = e.x != null ? e.x : f.format(new Date((long) (e.v * 1000)));
            lines.add(Component.text((i + 1) + ". ", i == 0 ? GOLD : DIM).append(Component.text(e.n, NAME))
                    .append(Component.text("  " + when, DIM)));
        }
        Holder h = holder(rows);
        return new View("The Last Player", "every holder of the title, first to latest", lines, h,
                h == null ? null : "first to end Steve", heads(rows, 1));
    }

    private static View duels(Ledger l, int page) {
        List<Ledger.Row> rows = l.top(Cat.DUEL_POINTS.id, Cat.DUEL_POINTS.kind, 5, false);
        List<Component> lines = new ArrayList<>();
        if (rows.isEmpty()) lines.add(empty("No duel fought yet. /duel <player>"));
        for (int i = 0; i < rows.size(); i++) {
            Ledger.Entry e = rows.get(i).e();
            Ledger.Entry w = l.get(Cat.DUEL_WINS.id, rows.get(i).id());
            lines.add(rank(i + 1, e.n, Cat.DUEL_POINTS.format(e.v), (w == null ? 0 : (long) w.v) + " wins"));
        }
        weekly(l, Cat.DUEL_WINS, lines);
        Holder h = holder(rows);
        return new View("The Duel Ladder", "+10 a win, more for an upset; -5 a loss", lines, h,
                h == null ? null : Cat.DUEL_POINTS.format(rows.get(0).e().v), heads(rows, 1));
    }

    private static View fishBig(Ledger l, int page) {
        View base = rankedView(l, Cat.FISH_BIG, "the heaviest fish ever landed");
        List<Component> lines = new ArrayList<>(base.lines());
        List<String> species = l.keys("fish_species:");
        species.sort(String::compareTo);
        if (!species.isEmpty()) {
            int per = 4, pages = (species.size() + per - 1) / per, p = Math.floorMod(page, pages);
            lines.add(Component.empty());
            lines.add(Component.text("Species records (" + (p + 1) + "/" + pages + ")", DIM).decorate(TextDecoration.BOLD));
            for (int i = p * per; i < Math.min(species.size(), p * per + per); i++) {
                List<Ledger.Row> r = l.top(species.get(i), Ledger.Kind.MAX, 1, false);
                if (r.isEmpty()) continue;
                Ledger.Entry e = r.get(0).e();
                lines.add(Component.text((e.x == null ? Records.pretty(species.get(i).substring(13)) : e.x) + "  ", NAME)
                        .append(Component.text(Cat.FISH_BIG.format(e.v), GOLD)).append(Component.text("  " + e.n, DIM)));
            }
        }
        return new View(base.title(), base.subtitle(), lines, base.statue(), base.statueCaption(), base.heads());
    }

    private static View firsts(Ledger l, int page) {
        List<Map.Entry<String, Ledger.Entry>> all = new ArrayList<>();
        for (var e : l.firsts().entrySet()) if (e.getKey().startsWith("boss:")) all.add(e);
        all.sort((a, b) -> Long.compare(a.getValue().t, b.getValue().t));
        List<Component> lines = new ArrayList<>();
        if (all.isEmpty()) lines.add(empty("Every boss still waits for its first slayer."));
        int per = 9, pages = Math.max(1, (all.size() + per - 1) / per), p = Math.floorMod(page, pages);
        for (int i = p * per; i < Math.min(all.size(), p * per + per); i++) {
            Ledger.Entry e = all.get(i).getValue();
            lines.add(Component.text(Ledger.firstLabel(e) + "  ", NAME).append(Component.text(e.n, GOLD)));
        }
        if (pages > 1) lines.add(Component.text("(" + (p + 1) + "/" + pages + ")", DIM));
        List<Ledger.Row> most = l.top(Cat.FIRSTS.id, Cat.FIRSTS.kind, 5, false);
        Holder h = holder(most);
        return new View("Hall of Firsts", "the first to bring down each boss", lines, h,
                h == null ? null : (long) most.get(0).e().v + " first kills", heads(most, 1));
    }

    // ------------------------------------------------------------------ entities

    /** The live entities of one exhibit. */
    static final class Stand {
        final Spec spec;
        final Location statueAt, boardAt, titleAt, trophyAt;
        final Location[] headAt = new Location[4];
        Mannequin statue;
        TextDisplay board, title;
        ItemDisplay trophy;
        final ItemDisplay[] heads = new ItemDisplay[4];
        String lastText = "";
        UUID statueId;
        boolean statueEmpty = true;
        final UUID[] headIds = new UUID[4];
        float spin;

        Stand(World w, Spec s) {
            this.spec = s;
            int sd = s.side();
            if (sd == 0) {                         // the apse, facing back down the nave
                statueAt = new Location(w, 0.5, HallWorld.FLOOR + 3, 105.5, 180, 0);
                boardAt = new Location(w, 0.5, HallWorld.FLOOR + 5.7, 108.3);
                titleAt = new Location(w, 0.5, HallWorld.FLOOR + 11.2, 101.5);
                trophyAt = new Location(w, 0.5, HallWorld.FLOOR + 9.3, 104.5);
                int i = 0;
                for (int x : new int[]{-3, 3}) for (int z : new int[]{103, 107}) headAt[i++] = new Location(w, x + 0.5, HallWorld.FLOOR + 2.35, z + 0.5);
            } else {
                int c = HallWorld.cz(s.bay());
                float yaw = sd > 0 ? 90 : -90;
                statueAt = new Location(w, sd * 10 + 0.5, HallWorld.FLOOR + 3, c + 0.5, yaw, 0);
                boardAt = new Location(w, sd * 13 + 0.5, HallWorld.FLOOR + 5.5, c + 0.5);
                titleAt = new Location(w, sd > 0 ? 6.85 : -5.85, HallWorld.FLOOR + 11.3, c + 0.5);
                trophyAt = new Location(w, sd > 0 ? 7.5 : -6.5, HallWorld.FLOOR + 9.0, c + 0.5);
                int i = 0;
                for (int dx : new int[]{8, 12}) for (int dz : new int[]{-2, 2})
                    headAt[i++] = new Location(w, sd * dx + 0.5, HallWorld.FLOOR + 2.35, c + dz + 0.5);
            }
        }

        void spawn() {
            World w = statueAt.getWorld();
            TextColor color = Objects.requireNonNullElse(TextColor.fromHexString(spec.color()), GOLD);
            title = w.spawn(titleAt, TextDisplay.class, d -> {
                base(d);
                d.setBillboard(Display.Billboard.VERTICAL);
                d.text(Component.text(spec.title().toUpperCase(java.util.Locale.ROOT), color).decorate(TextDecoration.BOLD));
                d.setTransformation(scale(1.35f));
                d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                d.setShadowed(true);
            });
            board = w.spawn(boardAt, TextDisplay.class, d -> {
                base(d);
                d.setBillboard(Display.Billboard.VERTICAL);
                d.setLineWidth(240);
                d.setBackgroundColor(Color.fromARGB(170, 14, 12, 18));
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setTransformation(scale(0.85f));
            });
            if (spec.trophy() != null) {
                ItemStack item = spec.trophy().get();
                trophy = w.spawn(trophyAt, ItemDisplay.class, d -> {
                    base(d);
                    d.setItemStack(item);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                    d.setBillboard(spec.spin() ? Display.Billboard.FIXED : Display.Billboard.VERTICAL);
                    d.setTransformation(scale(1.6f));
                    d.setGlowing(spec.spin());
                });
            }
            for (int i = 0; i < 4; i++) {
                final int k = i;
                heads[i] = w.spawn(headAt[i], ItemDisplay.class, d -> {
                    base(d);
                    d.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                    d.setBillboard(Display.Billboard.VERTICAL);
                    d.setTransformation(scale(1.1f));
                    d.setItemStack(new ItemStack(Material.AIR));
                });
                headIds[k] = null;
            }
            statue = w.spawn(statueAt, Mannequin.class, m -> {
                m.setPersistent(false);
                m.setRemoveWhenFarAway(false);
                m.setImmovable(true);
                m.setGravity(false);
                m.setInvulnerable(true);
                m.setSilent(true);
                m.setAI(false);
                m.addScoreboardTag(TrophyModule.TAG);
                m.setCustomNameVisible(true);
                Pose pose = spec.dress().pose();
                if (pose != null && Mannequin.validPoses().contains(pose)) m.setPose(pose, true);
                EntityEquipment eq = m.getEquipment();
                put(eq, EquipmentSlot.HAND, spec.dress().main());
                put(eq, EquipmentSlot.OFF_HAND, spec.dress().off());
                put(eq, EquipmentSlot.HEAD, spec.dress().head());
                put(eq, EquipmentSlot.CHEST, spec.dress().chest());
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    try { eq.setDropChance(slot, 0f); } catch (RuntimeException ignored) { }
                }
            });
            statueId = null;
            statueEmpty = false;            // forces the first refresh to dress the statue, holder or not
            lastText = "";
        }

        private static void put(EntityEquipment eq, EquipmentSlot slot, Supplier<ItemStack> s) {
            if (s != null) eq.setItem(slot, s.get());
        }

        private static void base(Display d) {
            d.setPersistent(false);
            d.addScoreboardTag(TrophyModule.TAG);
            d.setBrightness(new Display.Brightness(15, 15));
            d.setViewRange(0.6f);
        }

        boolean valid() {
            return statue != null && statue.isValid() && board != null && board.isValid();
        }

        void remove() {
            for (Entity e : new Entity[]{statue, board, title, trophy}) if (e != null) e.remove();
            for (ItemDisplay h : heads) if (h != null) h.remove();
        }

        /** Re-renders the board and swaps statue skin and heads if a record changed hands. */
        void refresh(Ledger l, int page) {
            View view = spec.source().render(l, page);
            Component text = Component.text(view.subtitle(), DIM).decorate(TextDecoration.ITALIC);
            for (Component line : view.lines()) text = text.appendNewline().append(line);
            String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(text);
            if (!plain.equals(lastText)) {
                board.text(text);
                lastText = plain;
            }
            Holder h = view.statue();
            UUID id = h == null ? null : h.id();
            if (!Objects.equals(id, statueId) || statueEmpty != (h == null)) {
                statueId = id;
                statueEmpty = h == null;
                if (h == null) {
                    statue.customName(Component.text("Unclaimed", DIM));
                    statue.setDescription(Component.text(spec.title(), DIM));
                } else {
                    statue.setProfile(ResolvableProfile.resolvableProfile().uuid(h.id()).name(h.name()).build());
                }
            }
            if (h != null) {
                Component name = Component.text(h.name(), NAME).decorate(TextDecoration.BOLD);
                statue.customName(name);
                statue.setDescription(Component.text(view.statueCaption() == null ? spec.title() : view.statueCaption(), GOLD));
            }
            for (int i = 0; i < 4; i++) {
                Holder hh = i < view.heads().size() ? view.heads().get(i) : null;
                UUID hid = hh == null ? null : hh.id();
                if (Objects.equals(hid, headIds[i]) && (hid != null || heads[i].getItemStack().getType() == Material.AIR)) continue;
                headIds[i] = hid;
                if (hh == null) heads[i].setItemStack(new ItemStack(Material.AIR));
                else {
                    ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                    head.setData(DataComponentTypes.PROFILE, ResolvableProfile.resolvableProfile().uuid(hh.id()).name(hh.name()).build());
                    heads[i].setItemStack(head);
                }
            }
            if (trophy != null && spec.spin()) {
                spin += (float) (Math.PI / 2);
                trophy.setInterpolationDelay(0);
                trophy.setInterpolationDuration(TrophyModule.REFRESH_TICKS);
                trophy.setTransformation(new Transformation(new Vector3f(), new Quaternionf(new AxisAngle4f(spin, 0, 1, 0)),
                        new Vector3f(1.6f, 1.6f, 1.6f), new Quaternionf()));
            }
        }
    }

    private static Transformation scale(float s) {
        return new Transformation(new Vector3f(), new Quaternionf(), new Vector3f(s, s, s), new Quaternionf());
    }
}
