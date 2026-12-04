package dk.ondskabensherre.eventyr.journal;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.Content;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.MaterialDef;
import dk.ondskabensherre.eventyr.content.MythicDef;
import dk.ondskabensherre.eventyr.content.MythicRules;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * The chapter books of the wiki (/wiki chapter:&lt;key&gt;). A chapter is a list of sections; its first page holds a
 * progress counter and a clickable table of the sections. Every entry is one line with its details on hover and its
 * own page on click. Chapters whose content file is missing return null and are hidden from the contents.
 */
final class Wiki {

    private final Lookup look;
    private final Content c;
    private final Entries entries;
    private final Progress progress;
    private final JournalData data;
    private final Path dataDir;
    private final UUID viewer;

    /** One titled list of lines; {@code glued} holds the indexes of lines that must stay with the line before. */
    private record Section(String title, List<Component> lines, java.util.Set<Integer> glued) {}

    /** A chapter before layout. */
    private static final class Doc {
        final List<Component> intro = new ArrayList<>();
        final List<Section> sections = new ArrayList<>();
        Section current;

        Doc intro(Component c) { intro.add(c); return this; }

        Doc introText(String text, TextColor color) {
            for (String l : TextWidth.wrap(text, TextWidth.LINE)) intro.add(Ui.rich(l, color));
            return this;
        }

        Doc section(String title) {
            current = new Section(title, new ArrayList<>(), new java.util.HashSet<>());
            sections.add(current);
            return this;
        }

        boolean glueNext;

        Doc line(Component c) {
            if (current == null) section("");
            if (glueNext) current.glued.add(current.lines.size());
            glueNext = false;
            current.lines.add(c);
            return this;
        }

        /** The next line stays on the same page as the previous one. */
        Doc glue() {
            glueNext = true;
            return this;
        }

        Doc text(String text, TextColor color) {
            for (String l : TextWidth.wrap(text, TextWidth.LINE)) line(Ui.rich(l, color));
            return this;
        }

        boolean isEmpty() {
            return sections.stream().allMatch(s -> s.lines.isEmpty());
        }
    }

    Wiki(Lookup look, Progress progress, JournalData data, Path dataDir, UUID viewer) {
        this.look = look;
        this.c = look.content;
        this.entries = new Entries(look);
        this.progress = progress;
        this.data = data;
        this.dataDir = dataDir;
        this.viewer = viewer;
    }

    /** The pages of a chapter, or null if it does not exist (or its content is missing). */
    List<Component> chapter(String key) {
        Doc d = switch (key) {
            case "weekly" -> weekly();
            case "weapons" -> items("Every weapon uses the same buttons: Right-click, Sneak + Right-click and F. "
                    + "Mythics add Sneak + F. Weapon mastery: kills give 20 XP; 100 real boss damage gives 1 XP. "
                    + "Levels 1-10 stay on the item. Level 5 unlocks particles; level 10 turns its name gold: "
                    + "+1 reach for spears/whips, +5% speed for other melee, +5% ranged/spell damage for ranged weapons. "
                    + "Mythics use the same small perks. Practice and dummies give no XP.", ItemDef::isWeapon, true);
            case "tools" -> items("A tool mines blocks up to its tier. Drills are a pickaxe and a shovel in one.", ItemDef::isTool, true);
            case "armor" -> armor();
            case "accessories" -> accessories();
            case "consumables" -> consumables();
            case "materials" -> materials();
            case "secret" -> secretWeapons();
            case "mythics" -> mythics();
            case "bosses" -> bosses();
            case "worldbosses" -> worldBosses();
            case "enemies" -> enemies();
            case "structures" -> structures();
            case "quests" -> quests();
            case "secrets" -> secrets();
            case "fish" -> fish();
            case "meals" -> meals();
            case "colosseum" -> colosseum();
            case "enchantments" -> enchantments();
            case "backpacks" -> backpacks();
            case "gangs" -> gangs();
            case "mage" -> mage();
            default -> null;
        };
        return d == null || d.isEmpty() ? null : layout(Ui.chapter(key), d);
    }

    /** "3/11"-style counter of a chapter for the contents page, or null if it has none. */
    String counter(String key) {
        return switch (key) {
            case "bosses" -> count(progress.bosses, look.bosses.keySet());
            case "structures" -> count(progress.structures, look.structures.keySet());
            case "quests" -> count(progress.quests, look.quests.keySet());
            case "secrets" -> count(progress.discoveries, look.discoveries.keySet());
            case "secret" -> count(progress.secrets, c.items.values().stream().filter(d -> ("secret".equals(d.rarity) || "immortal".equals(d.rarity))).map(d -> d.id).toList());
            case "fish" -> look.fish.isEmpty() ? null : count(progress.fish, look.fish.keySet());
            case "meals" -> look.meals.isEmpty() ? null : count(progress.meals, look.meals.keySet());
            case "worldbosses" -> look.worldBosses.isEmpty() || progress.worldBosses.isEmpty() ? null : count(progress.worldBosses, look.worldBosses.keySet());
            default -> null;
        };
    }

    /** True when the chapter has content to show. */
    boolean available(String key) {
        return switch (key) {
            case "fish" -> !look.fish.isEmpty();
            case "meals" -> !look.meals.isEmpty();
            case "colosseum" -> look.extras.colosseum != null;
            case "worldbosses" -> !look.worldBosses.isEmpty();
            case "enchantments" -> !look.enchants.isEmpty();
            case "backpacks" -> !look.packs.isEmpty();
            case "gangs" -> look.extras.gangs != null;
            case "mage" -> look.extras.mage != null;
            default -> true;
        };
    }

    private Doc weekly() {
        Doc d = new Doc().introText("Six goals for the whole friend group, drawn every Monday at 06:00 server time. Three shared goals and three personal goals, from 30 challenges. Use /weekly to see progress or /weekly claim [1-6] to collect rewards.", Tip.GOLD);
        d.section("How it works");
        d.text("Group progress is shared once per encounter and everyone can claim it; personal progress belongs to you. Only progress earned this week counts; mastery means reaching level 5 this week. Both End guardians means Keelwarden and Cantor of Absence. A new landmark means your first visit to a Task76/83 site location, even if you know another site of that type.", Tip.INK);
        d.text("Practice, test, creative, spectator and command-spawned kills do not count. The Hall of Records clean-play rules apply, including its five-minute admin-command cooldown. Ranked minigame wins count after returning safely; solo practice and forfeits do not.", Tip.MUTED);
        d.section("Rewards");
        d.text("Every claim gives a 16-emerald pouch. Challenges 1 and 4 each give one Armor Token: at most two weekly tokens per player. Challenge 3 unlocks the Weekly Wayfarer title; challenge 6 unlocks a gold trail. Your first claim gives a dated Challenger crest. Claim all six for the rare prism trail and Sixfold Challenger title. Cosmetics have no combat stats.", Tip.INK);
        d.text("Use /titles to wear a title, /weekly trail to cycle trails or turn them off, and right-click a pouch to open it when you have room. Queued items wait safely for inventory room and arrive automatically. Unclaimed goals expire at reset; already claimed rewards and cosmetic unlocks survive.", Tip.MUTED);
        d.section("Challenge pool");
        for (var g : dk.ondskabensherre.eventyr.weekly.Challenges.POOL)
            d.text((g.group() ? "Group: " : "Personal: ") + g.label(), Tip.INK);
        return d;
    }

    private static String count(java.util.Set<String> have, java.util.Collection<String> all) {
        int n = 0;
        for (String id : all) if (have.contains(id)) n++;
        return n + "/" + all.size();
    }

    // ------------------------------------------------------------------ layout

    private static List<Component> layout(Ui.Chapter ch, Doc d) {
        Map<Integer, Integer> starts = new HashMap<>();
        List<Component> pages = null;
        for (int pass = 0; pass < 2; pass++) {
            Map<Integer, Integer> found = new HashMap<>();
            Pages p = new Pages(0).header(Ui.header(ch));
            for (Component l : d.intro) p.line(l);
            boolean toc = d.sections.size() > 2;
            if (toc) {
                p.blank();
                for (int i = 0; i < d.sections.size(); i++) {
                    Section s = d.sections.get(i);
                    int page = starts.getOrDefault(i, 1);
                    String num = " " + page;
                    String title = TextWidth.fit(s.title, TextWidth.LINE - TextWidth.of("› ") - TextWidth.of(num));
                    p.line(Component.text("› ", Ui.DIVIDER).append(Ui.page(title, Tip.LINK, page)).append(Component.text(num, Tip.MUTED)));
                }
            }
            for (int i = 0; i < d.sections.size(); i++) {
                Section s = d.sections.get(i);
                if (s.lines.isEmpty()) continue;
                if (!s.title.isEmpty()) {
                    p.keep(Math.min(4, 1 + s.lines.size()));
                    if (!p.atTop()) p.blank();
                    found.put(i, p.nextPage());
                    p.line(Ui.section(s.title));
                } else {
                    found.put(i, p.nextPage());
                }
                for (int j = 0; j < s.lines.size(); j++) {
                    if (j + 1 < s.lines.size() && s.glued.contains(j + 1)) p.keep(2);
                    p.line(s.lines.get(j));
                }
            }
            pages = p.finish();
            starts = found;
        }
        return pages;
    }

    // ------------------------------------------------------------------ line helpers

    private Component itemLine(ItemDef d, String tag) {
        return itemLine(d, tag, 0);
    }

    /** {@code room} = pixels already used on the line before the item. */
    private Component itemLine(ItemDef d, String tag, int room) {
        String t = tag == null ? "" : " " + tag;
        String name = TextWidth.fit(d.name, TextWidth.LINE - room - TextWidth.of(t));
        TextComponent line = Tip.rarityName(name, d.rarity, true);
        return Ui.entry(line.append(Component.text(t, Tip.MUTED)), entries.item(d), look.targetOf(d));
    }

    private static Component line(String prefix, TextColor prefixColor, String name, TextColor color, String tag, Component tip, String target) {
        String t = tag == null ? "" : " " + tag;
        String n = TextWidth.fit(name, TextWidth.LINE - TextWidth.of(prefix) - TextWidth.of(t));
        Component text = Component.text(prefix, prefixColor).append(Component.text(n, color)).append(Component.text(t, Tip.MUTED));
        return Ui.entry(text, tip, target);
    }

    private static Component counterLine(String label, String count) {
        return Component.text(label + " ", Tip.MUTED).append(Component.text(count, Tip.DONE).decorate(TextDecoration.BOLD));
    }

    private List<ItemDef> list(Predicate<ItemDef> filter) {
        List<ItemDef> out = new ArrayList<>();
        for (ItemDef d : c.items.values()) {
            if (c.mythics.containsKey(d.id) || ("secret".equals(d.rarity) || "immortal".equals(d.rarity))) continue;
            if (filter.test(d)) out.add(d);
        }
        out.sort(Comparator.comparingInt((ItemDef d) -> d.tier).thenComparing(d -> d.type).thenComparing(d -> d.name));
        return out;
    }

    // ------------------------------------------------------------------ item chapters

    private Doc items(String intro, Predicate<ItemDef> filter, boolean typeTag) {
        Doc d = new Doc().introText(intro, Tip.MUTED);
        List<ItemDef> list = list(filter);
        d.intro(counterLine("Entries:", String.valueOf(list.size())));
        String stage = null;
        for (ItemDef i : list) {
            if (!ItemModule.stage(i.tier).equals(stage)) { stage = ItemModule.stage(i.tier); d.section(stage); }
            d.line(itemLine(i, typeTag ? i.type : null));
        }
        return d;
    }

    private Doc armor() {
        Doc d = new Doc().introText("Wear all four pieces of a set for its bonus. Click a set for its page.", Tip.MUTED);
        d.introText("Armor Forge: select a worn Eventyr piece. Spend materials or 3 Armor Tokens to raise that same piece "
                + "one tier, keeping its family, gems, reforges and enchants. Token upgrades stop at T8. Earn tokens from /bounty.", Tip.GOLD);
        List<SetDef> sets = new ArrayList<>(c.sets.values());
        sets.sort(Comparator.comparingInt(s -> s.tier));
        d.intro(counterLine("Sets:", String.valueOf(sets.size())));
        java.util.Set<String> inSet = new java.util.HashSet<>();
        String stage = null;
        for (SetDef s : sets) {
            if (!ItemModule.stage(s.tier).equals(stage)) { stage = ItemModule.stage(s.tier); d.section(stage); }
            String name = TextWidth.fit(s.name, TextWidth.LINE, true);
            d.line(Ui.entry(Component.text(name, Ui.SET).decorate(TextDecoration.BOLD), entries.set(s), "set:" + s.id));
            for (String p : s.pieces) {
                ItemDef i = c.items.get(p);
                if (i == null) continue;
                inSet.add(p);
                String n = TextWidth.fit(i.name, TextWidth.LINE - TextWidth.of("  "));
                d.line(Component.text("  ").append(Ui.entry(Tip.rarityName(n, i.rarity, true), entries.item(i), "item:" + i.id)));
            }
        }
        List<ItemDef> loose = list(i -> i.isArmor() && !inSet.contains(i.id));
        if (!loose.isEmpty()) {
            d.section("Other armor");
            for (ItemDef i : loose) d.line(itemLine(i, i.type));
        }
        return d;
    }

    private Doc accessories() {
        Doc d = new Doc().introText("Accessories work in your off-hand. A totem saves you once, then needs rest.", Tip.MUTED);
        List<ItemDef> totems = list(i -> "accessory".equals(i.type) && isTotem(i));
        List<ItemDef> rest = list(i -> "accessory".equals(i.type) && !isTotem(i));
        if (!totems.isEmpty()) { d.section("Totems"); for (ItemDef i : totems) d.line(itemLine(i, null)); }
        String stage = null;
        for (ItemDef i : rest) {
            if (!ItemModule.stage(i.tier).equals(stage)) { stage = ItemModule.stage(i.tier); d.section("Accessories · " + stage); }
            d.line(itemLine(i, null));
        }
        return d;
    }

    private static boolean isTotem(ItemDef d) {
        return d.id.contains("totem") || d.name.toLowerCase(Locale.ROOT).contains("totem");
    }

    private Doc consumables() {
        Doc d = new Doc().introText("Right-click to use. Summons call a boss on its arena altar.", Tip.MUTED);
        List<ItemDef> cons = list(i -> "consumable".equals(i.type));
        if (!cons.isEmpty()) { d.section("Potions, food & tricks"); for (ItemDef i : cons) d.line(itemLine(i, null)); }
        List<ItemDef> summons = new ArrayList<>();
        for (ItemDef i : c.items.values()) if ("summon".equals(i.type)) summons.add(i);
        summons.sort(Comparator.comparingInt(i -> i.tier));
        if (!summons.isEmpty()) { d.section("Boss summons"); for (ItemDef i : summons) d.line(itemLine(i, null)); }
        List<ItemDef> other = list(i -> !i.isWeapon() && !i.isTool() && !i.isArmor()
                && !List.of("accessory", "consumable", "summon").contains(i.type));
        if (!other.isEmpty()) { d.section("Other"); for (ItemDef i : other) d.line(itemLine(i, i.type)); }
        return d;
    }

    private Doc materials() {
        Doc d = new Doc().introText("Dropped by creatures, found in chests and refined. Click one to see where it drops and what it makes.", Tip.MUTED);
        List<MaterialDef> mats = new ArrayList<>(c.materials.values());
        mats.sort(Comparator.comparingInt((MaterialDef m) -> m.tier).thenComparing(m -> m.name));
        String stage = null;
        for (MaterialDef m : mats) {
            if (!ItemModule.stage(m.tier).equals(stage)) { stage = ItemModule.stage(m.tier); d.section(stage); }
            int uses = look.usedIn.getOrDefault("eventyr:" + m.id, java.util.Set.of()).size();
            String tag = uses > 0 ? "×" + uses : null;
            String name = TextWidth.fit(m.name, TextWidth.LINE - (tag == null ? 0 : TextWidth.of(" " + tag)));
            d.line(Ui.entry(Tip.rarityName(name, m.rarity, true).append(Component.text(tag == null ? "" : " " + tag, Tip.MUTED)),
                    entries.material(m), "material:" + m.id));
        }
        return d;
    }

    private Doc secretWeapons() {
        List<ItemDef> list = new ArrayList<>();
        for (ItemDef i : c.items.values()) if (("secret".equals(i.rarity) || "immortal".equals(i.rarity))) list.add(i);
        if (list.isEmpty()) return null;
        Doc d = new Doc().introText("Weapons dreamed up by the Exile. Each is found by doing something strange. "
                + "Until you own one it stays a riddle.", Tip.MUTED);
        d.intro(counterLine("Found:", counter("secret")));
        d.section("");
        for (ItemDef i : list) {
            if (progress.secrets.contains(i.id)) {
                d.line(Component.text("✪ ", TextColor.color(0x000000)).append(itemLine(i, i.type, TextWidth.of("✪ "))));
            } else {
                JsonElement src = i.sourceValue();
                String hint = src != null && src.isJsonObject() ? Lookup.str(src.getAsJsonObject(), "hint", "") : "";
                Tip t = new Tip().line(Component.text("???", Tip.GREY).decorate(TextDecoration.BOLD))
                        .line("A secret " + i.type, Tip.DARK).blank().lore(hint);
                d.line(line("✧ ", Tip.UNKNOWN, "???", Tip.UNKNOWN, i.type, t.build(), "item:" + i.id));
            }
        }
        return d;
    }

    private Doc mythics() {
        MythicRules rules = c.mythicRules;
        Doc d = new Doc().introText("Eight weapons that exist only once in the world. Whoever holds one is known to all.", Tip.MUTED);
        Map<String, String> holders = Hooks.mythicHolders();
        int claimed = 0;
        if (holders != null) for (String h : holders.values()) if (h != null && !h.isEmpty()) claimed++;
        d.intro(counterLine("Claimed:", holders == null ? "?" : claimed + "/" + c.mythics.size()));
        d.section("The rules");
        for (MythicRules.Rule r : rules.bond_rules) {
            Tip t = new Tip().line(Component.text(r.title, Tip.GOLD).decorate(TextDecoration.BOLD)).wrapped(r.text, Tip.WHITE, "");
            d.line(line("• ", Tip.MUTED, r.title, Tip.INK, null, t.build(), null));
        }
        d.section("The eight");
        for (MythicDef m : c.mythics.values()) {
            ItemDef i = c.items.get(m.item);
            if (i == null) continue;
            String holder = holders == null ? null : holders.get(m.item);
            Tip t = new Tip().line(Tip.rarityName(i.name, i.rarity, false).decorate(TextDecoration.BOLD));
            if (m.epithet != null) t.line(m.epithet, Tip.GOLD);
            t.line(holder == null ? "Holder unknown" : holder.isEmpty() ? "Unclaimed" : "Held by " + holder, holder != null && !holder.isEmpty() ? Tip.RED : Tip.GREEN);
            if (m.playstyle != null) t.blank().wrapped(m.playstyle, Tip.WHITE, "");
            String name = TextWidth.fit(i.name, TextWidth.LINE - 10, true);
            d.line(Ui.entry(Component.text("✵ ", Ui.chapter("mythics").color())
                    .append(Tip.rarityName(name, i.rarity, true).decorate(TextDecoration.BOLD)), t.build(), "mythic:" + m.item));
            String sub = holder == null ? (m.epithet == null ? "" : m.epithet) : holder.isEmpty() ? "Unclaimed" : "Held by " + holder;
            d.glue().line(Component.text("   " + TextWidth.fit(sub, TextWidth.LINE - 12), holder != null && !holder.isEmpty() ? Ui.BOSS : Tip.MUTED));
        }
        return d;
    }

    // ------------------------------------------------------------------ creatures

    private Doc bosses() {
        Doc d = new Doc().introText("Use a boss's summon item on the altar in its arena. Click a boss for its fight.", Tip.MUTED);
        d.introText("/bounty shows two shared hunts, refreshed at 06:00 server time from released bosses your group has unlocked. "
                + "Each damage contributor earns 1 Armor Token per target per day, even offline. Boards show the hunts; gold locator markers point the way. "
                + "Boss loot includes Forge materials, family armor at its reward tier and a cosmetic Victory Crest. "
                + "Scouting an unbeaten structure boss costs half price, rounded up, until the group's first kill.", Tip.GOLD);
        d.intro(counterLine("Defeated:", counter("bosses")));
        List<JsonObject> list = new ArrayList<>(look.bosses.values());
        list.sort(Comparator.comparingDouble(b -> Lookup.num(b, "tier", 0)));
        d.section("");
        for (JsonObject b : list) {
            String id = Lookup.str(b, "id", "?");
            boolean dead = progress.bosses.contains(id);
            Component tip = entries.boss(b, dead);
            d.line(line(dead ? "✔ " : "☠ ", dead ? Tip.DONE : Ui.BOSS, Lookup.str(b, "name", id), Ui.BOSS, null, tip, "boss:" + id));
            d.glue().line(Component.text("   " + TextWidth.fit(Lookup.str(b, "title", ""), TextWidth.LINE - 12), Tip.MUTED));
        }
        return d;
    }

    private Doc worldBosses() {
        if (look.worldBosses.isEmpty()) return null;
        Doc d = new Doc().introText("Giants that rise somewhere in the world and call every player to arms.", Tip.MUTED);
        d.introText("World bosses can be daily /bounty targets. Contribute damage for one Armor Token per target per day. "
                + "Their loot and crates include Forge supplies, family armor at the boss reward tier and a cosmetic Victory Crest. "
                + "Mythics nobody has ever owned have half their former normal drop odds; released, previously owned mythics keep their odds. "
                + "The one-copy rule remains.", Tip.GOLD);
        String cnt = counter("worldbosses");
        if (cnt != null) d.intro(counterLine("Defeated:", cnt));
        d.section("");
        for (JsonObject b : look.worldBosses.values()) {
            String id = Lookup.str(b, "id", "?");
            boolean dead = progress.worldBosses.contains(id);
            d.line(line(dead ? "✔ " : "☄ ", dead ? Tip.DONE : Ui.BOSS, Lookup.str(b, "name", id), Ui.BOSS, null, entries.generic(b, Tip.RED), "wboss:" + id));
            String title = Lookup.str(b, "title", null);
            if (title != null) d.glue().line(Component.text("   " + TextWidth.fit(title, TextWidth.LINE - 12), Tip.MUTED));
        }
        return d;
    }

    private Doc enemies() {
        Doc d = new Doc().introText("Eventyr's creatures by region. T = tier; fight the ones your gear can handle.", Tip.MUTED);
        d.intro(counterLine("Creatures:", String.valueOf(look.mobs.size())));
        Map<String, List<JsonObject>> byRegion = new LinkedHashMap<>();
        List<JsonObject> list = new ArrayList<>(look.mobs.values());
        list.sort(Comparator.comparingInt(Wiki::dimOrder).thenComparingDouble(m -> Lookup.num(m, "tier", 0)));
        for (JsonObject m : list) byRegion.computeIfAbsent(region(m), k -> new ArrayList<>()).add(m);
        for (Map.Entry<String, List<JsonObject>> e : byRegion.entrySet()) {
            d.section(e.getKey());
            for (JsonObject m : e.getValue())
                d.line(line("", Tip.MUTED, Lookup.str(m, "name", "?"), Ui.MOB, null, entries.mob(m), "mob:" + Lookup.str(m, "id", "?")));
        }
        return d;
    }

    private static int dimOrder(JsonObject m) {
        JsonObject r = m.has("region") && m.get("region").isJsonObject() ? m.getAsJsonObject("region") : null;
        return switch (Lookup.str(r, "dimension", "overworld")) { case "nether" -> 1; case "end" -> 2; default -> 0; };
    }

    private static String region(JsonObject m) {
        JsonObject r = m.has("region") && m.get("region").isJsonObject() ? m.getAsJsonObject("region") : null;
        String dim = Lookup.str(r, "dimension", "overworld");
        List<String> biomes = Lookup.strings(r, "biomes");
        if (biomes.isEmpty() || biomes.contains("*")) {
            if (!Lookup.strings(r, "structures").isEmpty() && biomes.isEmpty()) return "In structures";
            return switch (dim) { case "nether" -> "The Nether"; case "end" -> "The End"; default -> "Everywhere"; };
        }
        String b = biomes.get(0);
        return RegionNames.of(b.substring(b.indexOf(':') + 1));
    }

    // ------------------------------------------------------------------ world

    private Doc structures() {
        Doc d = new Doc().introText("✔ = you have been there. Places you find are drawn on your map, boss arenas get a waypoint.", Tip.MUTED);
        d.intro(counterLine("Found:", counter("structures")));
        List<JsonObject> list = new ArrayList<>(look.structures.values());
        list.sort(Comparator.comparingInt((JsonObject s) -> switch (Lookup.str(s, "dimension", "overworld")) {
            case "nether" -> 1; case "end" -> 2; default -> 0; }).thenComparing(s -> Lookup.str(s, "name", "")));
        String dim = null;
        for (JsonObject s : list) {
            String dm = Lookup.str(s, "dimension", "overworld");
            if (!dm.equals(dim)) { dim = dm; d.section(ItemModule.cap(Entries.dimension(dm).replace("the ", ""))); }
            String id = Lookup.str(s, "id", "?");
            boolean found = progress.structures.contains(id);
            JournalData.Spot at = data == null ? null : data.structures.get(id);
            d.line(line(found ? "✔ " : "⌂ ", found ? Tip.DONE : Ui.PLACE, Lookup.str(s, "name", id), found ? Tip.DONE : Tip.INK,
                    look.arenaBoss.containsKey(id) ? "⚔" : null, entries.structure(s, at == null ? (found ? "?" : null) : at.text()), "structure:" + id));
        }
        return d;
    }

    private Doc quests() {
        Doc d = new Doc().introText("Quest scrolls wait on lecterns in ruins and shrines. Their rewards are some of the strangest items there are.", Tip.MUTED);
        d.intro(counterLine("Completed:", counter("quests")));
        d.section("");
        for (JsonObject q : look.quests.values()) {
            String id = Lookup.str(q, "id", "?");
            boolean done = progress.quests.contains(id);
            d.line(line(done ? "✔ " : "✎ ", done ? Tip.DONE : Tip.LINK, Lookup.str(q, "name", id), done ? Tip.DONE : Tip.INK, null, entries.quest(q, done), "quest:" + id));
        }
        return d;
    }

    private Doc secrets() {
        Doc d = new Doc().introText("Strange things happen in this world. Each one you witness is written here.", Tip.MUTED);
        d.intro(counterLine("Found:", counter("secrets")));
        d.section("");
        for (JsonObject s : look.discoveries.values()) {
            String id = Lookup.str(s, "id", "?");
            if (progress.discoveries.contains(id)) {
                Tip t = new Tip().line(Component.text(Lookup.str(s, "name", id), Tip.GOLD).decorate(TextDecoration.BOLD))
                        .wrapped(Lookup.str(s, "how", ""), Tip.GREY, "").blank().lore(Lookup.str(s, "moment", ""));
                d.line(line("✦ ", Tip.HEAD, Lookup.str(s, "name", id), Tip.HEAD, null, t.build(), "secret:" + id));
            } else {
                Tip t = new Tip().line(Component.text("???", Tip.GREY).decorate(TextDecoration.BOLD)).lore(Lookup.str(s, "hint", ""));
                d.line(line("✧ ", Tip.UNKNOWN, "???", Tip.UNKNOWN, null, t.build(), "secret:" + id));
            }
        }
        return d;
    }

    // ------------------------------------------------------------------ extras

    private Doc fish() {
        if (look.fish.isEmpty()) return null;
        Doc d = new Doc().introText("Everything you have pulled out of water, lava and the void. Every species can bite in any water; rod and luck gates still apply. Rarer fish fight harder.", Tip.MUTED);
        d.text("Peak Treasury (/eshop): four emerald rods above Brinecrown, from 4096 to 18432 emeralds. Luck 80–120, 6000–30000 kg, up to 40% double and 20% triple catches; giant weight x1.75–4.5. Multi-catches share one roll and never duplicate the Old Slapper.",Tip.INK);
        d.text("Legendary, mythical and exotic catches award rare materials as well as better XP and sale prices. Giants can drop Leviathan's Earbone (4%) or Greatwater Memory (2%); whales also roll Whalesong Spindle (6%); mythical/exotic giants roll Abyssal Triplet Pearl (3%). Equip these in /artifacts.",Tip.INK);
        int variants = 0;
        for (String v : progress.variants) if (v.contains(":") && look.fish.containsKey(v.substring(0, v.indexOf(':')))) variants++;
        d.intro(counterLine("Species:", counter("fish")));
        d.intro(counterLine("Variants caught:", String.valueOf(variants)));
        for (JsonObject r : look.fishRarities.values()) {
            String rid = Lookup.str(r, "id", "?");
            List<JsonObject> list = look.fish.values().stream().filter(f -> rid.equals(Lookup.str(f, "rarity", ""))).toList();
            if (list.isEmpty()) continue;
            int caught = (int) list.stream().filter(f -> progress.fish.contains(Lookup.str(f, "id", ""))).count();
            d.section(Lookup.str(r, "name", rid) + " " + caught + "/" + list.size());
            TextColor color = look.fishColor(rid, true);
            for (JsonObject f : list) {
                String id = Lookup.str(f, "id", "?");
                boolean got = progress.fish.contains(id);
                List<String> vs = new ArrayList<>();
                for (JsonObject v : look.fishVariants.values()) if (progress.variants.contains(id + ":" + Lookup.str(v, "id", ""))) vs.add(Lookup.str(v, "name", "?"));
                String tag = got && !vs.isEmpty() ? "★" + vs.size() : null;
                d.line(line(got ? "⚓ " : "· ", got ? color : Tip.UNKNOWN, got ? Lookup.str(f, "name", id) : "???", got ? color : Tip.UNKNOWN,
                        tag, entries.fish(f, got, vs), "fish:" + id));
            }
        }
        if (!look.fishVariants.isEmpty()) {
            d.section("Variants");
            for (JsonObject v : look.fishVariants.values()) {
                Tip t = new Tip().line(Component.text(Lookup.str(v, "name", "?"), Tip.AQUA).decorate(TextDecoration.BOLD))
                        .line("Chance " + Lookup.percent(Lookup.num(v, "chance", 0)) + " · worth ×" + Lookup.fmt(Lookup.num(v, "price", 1)), Tip.GREY);
                JsonObject cond = v.has("condition") && v.get("condition").isJsonObject() ? v.getAsJsonObject("condition") : null;
                if (cond != null && !cond.isEmpty()) t.wrapped("Only " + String.join(", ", Entries.facts(cond)).toLowerCase(Locale.ROOT), Tip.WHITE, "");
                d.line(line("✦ ", TextColor.color(0x9A6A00), Lookup.str(v, "name", "?"), Tip.INK, null, t.build(), null));
            }
        }
        thingSection(d, "Rods", look.rods, "rod", "T");
        thingSection(d, "Baits", look.baits, "bait", null);
        thingSection(d, "Fishing gear", look.gear, "gear", null);
        return d;
    }

    private void thingSection(Doc d, String title, Map<String, JsonObject> things, String kind, String tierTag) {
        if (things.isEmpty()) return;
        d.section(title);
        for (JsonObject o : things.values()) {
            String tag = tierTag != null && o.has("tier") ? tierTag + (int) Lookup.num(o, "tier", 0) : null;
            d.line(line("", Tip.MUTED, Lookup.str(o, "name", "?"), Ui.WATER, tag, entries.generic(o, Tip.AQUA), kind + ":" + Lookup.str(o, "id", "?")));
        }
    }

    private Doc meals() {
        if (look.meals.isEmpty()) return null;
        Doc d = new Doc().introText("Cook a meal once and it is written down here. One meal buff at a time; a new meal replaces the old.", Tip.MUTED);
        d.intro(counterLine("Known:", counter("meals")));
        Map<String, List<JsonObject>> groups = new LinkedHashMap<>();
        for (JsonObject m : look.meals.values()) {
            String g = Lookup.str(m, "station", Lookup.str(m, "category", Lookup.str(m, "rarity", "")));
            groups.computeIfAbsent(g == null ? "" : Lookup.pretty(g.substring(g.indexOf(':') + 1)), k -> new ArrayList<>()).add(m);
        }
        for (Map.Entry<String, List<JsonObject>> e : groups.entrySet()) {
            d.section(e.getKey().isEmpty() ? "Meals" : e.getKey());
            for (JsonObject m : e.getValue()) {
                String id = Lookup.str(m, "id", "?");
                boolean known = progress.meals.contains(id);
                Component tip = known ? entries.generic(m, Tip.GOLD)
                        : new Tip().line(Component.text("???", Tip.GREY).decorate(TextDecoration.BOLD)).line("Cook it to learn it.", Tip.DARK).build();
                d.line(line(known ? "♨ " : "· ", known ? Ui.chapter("meals").color() : Tip.UNKNOWN, known ? Lookup.str(m, "name", id) : "???",
                        known ? Tip.INK : Tip.UNKNOWN, null, tip, "meal:" + id));
            }
        }
        return d;
    }

    private Doc colosseum() {
        JsonObject col = look.extras.colosseum;
        if (col == null) return null;
        Doc d = new Doc().introText(Lookup.str(col, "summary", "A floating arena of endless waves."), Tip.MUTED);
        List<String> sees = Lookup.strings(col, "player_sees");
        if (!sees.isEmpty()) {
            d.section("How it works");
            for (String s : sees) { d.text("• " + s, Tip.INK); }
        }
        List<JsonObject> affixes = Lookup.objects(col, "affixes");
        if (!affixes.isEmpty()) {
            d.section("Affixes");
            for (JsonObject a : affixes) {
                TextColor color = Tip.INK;
                try { color = TextColor.color(Ui.darken(Integer.parseInt(Lookup.str(a, "color", "#555555").substring(1), 16))); }
                catch (RuntimeException ignored) { /* default ink */ }
                Tip t = new Tip().line(Component.text(Lookup.str(a, "name", "?"), Tip.GOLD).decorate(TextDecoration.BOLD))
                        .line("From wave " + (int) Lookup.num(a, "min_wave", 1) + (Lookup.str(a, "boss_ok", "false").equals("true") ? " · bosses too" : ""), Tip.GREY)
                        .blank().wrapped(Lookup.str(a, "description", ""), Tip.WHITE, "");
                d.line(line("◆ ", color, Lookup.str(a, "name", "?"), color, "w" + (int) Lookup.num(a, "min_wave", 1), t.build(), null));
            }
        }
        List<JsonObject> titles = Lookup.objects(col, "titles");
        if (!titles.isEmpty()) {
            d.section("Titles");
            for (JsonObject t : titles) {
                String wave = "Wave " + (int) Lookup.num(t, "wave", 0) + ": ";
                d.line(Component.text(wave, Tip.MUTED).append(Component.text(TextWidth.fit(Lookup.str(t, "title", "?"),
                        TextWidth.LINE - TextWidth.of(wave)), Tip.HEAD)));
            }
        }
        JsonObject rewards = col.has("rewards") && col.get("rewards").isJsonObject() ? col.getAsJsonObject("rewards") : null;
        if (rewards != null && !Lookup.objects(rewards, "brackets").isEmpty()) {
            d.section("Spoils");
            for (JsonObject b : Lookup.objects(rewards, "brackets")) {
                Tip t = new Tip().line(Component.text("Waves " + (int) Lookup.num(b, "from", 1) + "–" + (int) Lookup.num(b, "to", 1), Tip.GOLD));
                for (JsonObject e : Lookup.objects(b, "entries")) t.line("  " + look.refName(Lookup.str(e, "item", "?")), Tip.WHITE);
                d.line(line("◇ ", Ui.DIVIDER, "Waves " + (int) Lookup.num(b, "from", 1) + "–" + (int) Lookup.num(b, "to", 1), Tip.INK,
                        Lookup.objects(b, "entries").size() + " prizes", t.build(), null));
            }
            d.text("After 100, every further ten waves unlocks a new numbered pool with +25% of the wave-100 material template per decade. Rewards never fall back to earlier pools.",Tip.INK);
            d.section("Depth artifacts");
            for(JsonObject milestone:Lookup.objects(rewards,"milestones")) {
                for(String id:Lookup.strings(milestone,"items")) {
                    ItemDef item=look.content.items.get(id);
                    if(item!=null) d.line(line("◆ ",Tip.GOLD,item.name,Tip.INK,"w"+(int)Lookup.num(milestone,"wave",0),entries.item(item),"item:"+id));
                }
            }
            d.text("Unbroken Ovation: any three different arena artifacts grant +8 HP, +4 damage, +10% speed and +2 HP on hostile kills (shared 3s cooldown). Jackpot items never enter the shrine or other loot pools.",Tip.INK);
        }
        leaderboard(d);
        return d;
    }

    /** Best waves from plugins/Eventyr/colosseum.yml (written by the Colosseum module). */
    private void leaderboard(Doc d) {
        Path file = dataDir.resolve("colosseum.yml");
        if (!Files.exists(file)) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file.toFile());
        ConfigurationSection ps = y.getConfigurationSection("players");
        if (ps == null) return;
        record Row(String id, String name, int wave) {}
        List<Row> rows = new ArrayList<>();
        for (String k : ps.getKeys(false)) rows.add(new Row(k, ps.getString(k + ".name", "?"), ps.getInt(k + ".wave")));
        if (rows.isEmpty()) return;
        rows.sort((a, b) -> Integer.compare(b.wave, a.wave));
        d.section("Records");
        int rank = 1;
        for (Row r : rows) {
            if (rank > 10) break;
            boolean me = viewer != null && viewer.toString().equals(r.id);
            d.line(Component.text((rank++) + ". ", Tip.MUTED).append(Component.text(TextWidth.fit(r.name, 70), me ? Tip.DONE : Tip.INK))
                    .append(Component.text(" wave " + r.wave, Tip.MUTED)));
        }
        for (Row r : rows) if (viewer != null && viewer.toString().equals(r.id) && rows.indexOf(r) >= 10)
            d.line(Component.text("You: wave " + r.wave, Tip.DONE));
    }

    private Doc enchantments() {
        if (look.enchants.isEmpty()) return null;
        Doc d = new Doc().introText("Eventyr's own enchantments, on top of the vanilla ones.", Tip.MUTED);
        d.section("");
        for (Extras.Ench e : look.enchants.values())
            d.line(line("✺ ", Ui.ARCANE, e.name(), Ui.ARCANE, Entries.roman(e.max()), entries.enchant(e), "ench:" + e.id()));
        return d;
    }

    private Doc backpacks() {
        if (look.packs.isEmpty()) return null;
        Doc d = new Doc().introText("Craft a backpack, then upgrade it in a crafting grid: the contents come along.", Tip.MUTED);
        d.section("Backpacks");
        for (JsonObject t : look.packs.values())
            d.line(line("▣ ", Ui.chapter("backpacks").color(), Lookup.str(t, "name", "?"), Tip.INK, String.valueOf((int) Lookup.num(t, "slots", 9)),
                    entries.generic(t, Tip.GOLD), "pack:" + Lookup.str(t, "id", "?")));
        if (!look.upgrades.isEmpty()) {
            d.section("Upgrades");
            for (JsonObject u : look.upgrades.values())
                d.line(line("✚ ", Ui.chapter("backpacks").color(), Lookup.str(u, "name", "?"), Tip.INK, null,
                        entries.generic(u, Tip.GOLD), "upgrade:" + Lookup.str(u, "id", "?")));
        }
        return d;
    }

    private Doc gangs() {
        JsonObject g = look.extras.gangs;
        if (g == null) return null;
        TextColor col = Ui.chapter("gangs").color();
        JsonObject settings = g.has("settings") && g.get("settings").isJsonObject() ? g.getAsJsonObject("settings") : new JsonObject();
        int wipe = (int) Lookup.num(settings, "wipe_seconds", 180);
        Doc d = new Doc().introText("Rare roaming gangs. Beat EVERY member within " + (wipe / 60) + " minutes of the first kill and "
                + "everyone who fought gets that gang's pet.", Tip.MUTED);
        java.util.Set<String> known = new java.util.HashSet<>();
        org.bukkit.entity.Player viewerP = org.bukkit.Bukkit.getPlayer(viewer);
        String bonded = null;
        if (viewerP != null) {
            String k = viewerP.getPersistentDataContainer().get(dk.ondskabensherre.eventyr.Keys.key("pet_known"), org.bukkit.persistence.PersistentDataType.STRING);
            if (k != null && !k.isEmpty()) known.addAll(java.util.Arrays.asList(k.split(",")));
            String b = viewerP.getPersistentDataContainer().get(dk.ondskabensherre.eventyr.Keys.key("pet_bond_of"), org.bukkit.persistence.PersistentDataType.STRING);
            if (b != null && b.indexOf('|') > 0) bonded = b.substring(0, b.indexOf('|'));
        }
        Map<String, JsonObject> pets = new LinkedHashMap<>();
        if (g.has("pets") && g.get("pets").isJsonArray())
            for (var e : g.getAsJsonArray("pets")) if (e.isJsonObject()) pets.put(Lookup.str(e.getAsJsonObject(), "id", "?"), e.getAsJsonObject());
        d.section("Gangs");
        if (g.has("gangs") && g.get("gangs").isJsonArray()) for (var e : g.getAsJsonArray("gangs")) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            Tip t = new Tip();
            t.line(Component.text(Lookup.str(o, "name", "?"), TextColor.fromHexString(Lookup.str(o, "color", "#A0A0A0"))).decorate(TextDecoration.BOLD));
            List<String> biomes = Lookup.strings(o, "biomes");
            java.util.Set<String> regions = new java.util.LinkedHashSet<>();
            for (String b : biomes) regions.add(RegionNames.of(b.substring(b.indexOf(':') + 1)));
            t.line(String.join(", ", regions), Tip.GREY);
            t.blank().lore(Lookup.str(o, "description", ""));
            t.blank();
            int total = 0;
            if (o.has("members") && o.get("members").isJsonArray()) for (var me : o.getAsJsonArray("members")) {
                JsonObject m = me.getAsJsonObject();
                int n = (int) Lookup.num(m, "count", 1);
                total += n;
                JsonObject mob = look.mobs.get(Lookup.str(m, "mob", ""));
                t.wrapped(n + "x " + Lookup.str(mob, "name", Lookup.pretty(Lookup.str(m, "mob", "?"))) + ": " + Lookup.str(m, "role", ""), Tip.WHITE, "  ");
            }
            JsonObject pet = pets.get(Lookup.str(o, "pet", ""));
            if (pet != null) t.blank().wrapped("Reward: " + Lookup.str(pet, "name", "?") + " (pet)", Tip.GOLD, "");
            String first = o.has("members") && o.getAsJsonArray("members").size() > 0
                    ? Lookup.str(o.getAsJsonArray("members").get(0).getAsJsonObject(), "mob", null) : null;
            d.line(line("⚑ ", col, Lookup.str(o, "name", "?"), Tip.INK, total + " foes", t.build(), first != null && look.mobs.containsKey(first) ? "mob:" + first : null));
        }
        d.section("Pets");
        d.text("Eight safe companions also come from rare End drops, giant catches, Bellhart, Vhalzun, The Unwritten, the Laurel Shrine and the Emerald Parrot Whistle. Hover each entry for its source and chance.", Tip.GOLD);
        for (JsonObject p : pets.values()) {
            String id = Lookup.str(p, "id", "?");
            Tip t = new Tip();
            t.line(Component.text(Lookup.str(p, "name", "?"), TextColor.fromHexString(Lookup.str(p, "color", "#A0A0A0"))).decorate(TextDecoration.BOLD));
            t.blank().lore(Lookup.str(p, "description", ""));
            t.blank().wrapped("Earn: " + Lookup.str(p, "source_text", "Defeat its roaming gang."), Tip.GOLD, "");
            t.blank().wrapped("Perk: " + Lookup.str(p, "perk_text", "-"), Tip.GREEN, "");
            t.wrapped(p.has("companion") && p.get("companion").getAsBoolean()
                    ? "Safe cosmetic companion; utility sleeps in PvP and while sitting."
                    : "Health: " + (Lookup.num(p, "health", 7) / 2) + " hearts", Tip.WHITE, "");
            String tag = id.equals(bonded) ? "yours" : known.contains(id) ? "known" : null;
            d.line(line(known.contains(id) ? "✔ " : "• ", known.contains(id) ? Tip.DONE : col, Lookup.str(p, "name", "?"), Tip.INK, tag, t.build(), null));
        }
        d.section("Pet rules");
        d.text("One active pet per player. A different charm asks twice before switching. Rare companions keep their charms when put away; switching from an original gang pet releases it.", Tip.INK);
        d.text("Right-click the charm to summon or dismiss. The charm is soulbound: you keep it when you die, and it cannot be dropped, traded or stored.", Tip.INK);
        d.text("/pet dismisses. /pet sit waits in place; /pet follow resumes following; /pet info shows your bond. New companions survive damage and owner death. Their small utility is disabled during duels, practice, recent PvP and sitting.", Tip.INK);
        d.text("Original gang pets can be hurt by mobs, enemy players, fire, lava, falls and explosions. Your team cannot hurt them.", Tip.INK);
        d.text("If your inventory is full when a rare companion is earned, it waits safely on your bond record. Make room and use /pet info to receive its charm.", Tip.INK);
        d.text("The four original gang pets can die for good: their charm becomes Remains. The eight rare companions are safe and keep their bond.", Tip.HEAD);
        d.text("A dismissed pet is safe and heals over time. Pets never fight and never block your way.", Tip.INK);
        return d;
    }

    private Doc mage() {
        JsonObject g = look.extras.mage;
        if (g == null) return null;
        JsonObject s = g.has("settings") && g.get("settings").isJsonObject() ? g.getAsJsonObject("settings") : new JsonObject();
        JsonObject st = g.has("stock") && g.get("stock").isJsonObject() ? g.getAsJsonObject("stock") : new JsonObject();
        int stay = (int) Lookup.num(s, "stay_seconds", 600);
        Doc d = new Doc().introText("Emeralds are the money of Eventyr. Spend them on the rarest wares a traveller can find.", Tip.MUTED);
        d.section("Emeralds");
        d.text("Emeralds are the top currency. You earn them from fishmongers, the Colosseum, quests, loot and some foes.", Tip.INK);
        d.text("An emerald block is worth 9 emeralds. Shops count both and pay your change in emeralds.", Tip.INK);
        d.text("Big fish sales are paid in emerald blocks.", Tip.INK);
        d.section("The Wandering Mage");
        d.text("Now and then a robed mage with a glowing staff appears near a player, far from spawn. Everyone hears it.", Tip.INK);
        d.text("He stays about " + Math.max(1, stay / 60) + " minutes, then vanishes in a puff of smoke.", Tip.INK);
        d.text("Right-click him to see his wares: potions, enchanted books, maps to hidden places and rare materials. "
                + "Stock is limited and shared by everyone.", Tip.INK);
        int legend = (int) Math.round(1 / Math.max(0.01, Lookup.num(st, "legendary_chance", 0.125)));
        d.text("If you are lucky he carries an epic material. About once in " + legend + " visits he even has a legendary one, "
                + "for a steep price in emerald blocks.", Tip.GOLD);
        d.section("Do not hit him");
        d.text("One hit and the shop closes for everyone. He fights back with magic and soon storms off.", Tip.HEAD);
        d.text("Watch for his spells: a charging bolt, a violet rune circle under your feet and a ring that blasts you away.", Tip.INK);
        d.text("Killing him gives nothing. His staff, his emeralds and his wares all crumble to dust.", Tip.HEAD);
        return d;
    }

    /** Region names by biome (the same grouping the world titles use). */
    static final class RegionNames {
        private static final Map<String, String> NAMES = new HashMap<>();

        static {
            put("Greenreach", "forest", "birch_forest", "old_growth_birch_forest", "flower_forest", "plains", "sunflower_plains", "meadow");
            put("Blossom Vale", "cherry_grove");
            put("Gloamwood", "dark_forest", "pale_garden");
            put("Needlewood", "taiga", "old_growth_pine_taiga", "old_growth_spruce_taiga", "snowy_taiga");
            put("Sunscorch Steppe", "savanna", "savanna_plateau", "windswept_savanna");
            put("Sandsworn Dunes", "desert");
            put("Redmesa", "badlands", "eroded_badlands", "wooded_badlands");
            put("Frostmarch", "snowy_plains", "ice_spikes", "snowy_slopes", "grove", "frozen_river", "snowy_beach");
            put("Galeridge", "windswept_hills", "windswept_forest", "windswept_gravelly_hills");
            put("Skyteeth Peaks", "frozen_peaks", "jagged_peaks", "snowy_peaks", "stony_peaks");
            put("Mirefen", "swamp", "mangrove_swamp");
            put("Vinecoil Jungle", "jungle", "sparse_jungle", "bamboo_jungle");
            put("Brinecoast", "ocean", "lukewarm_ocean", "warm_ocean", "cold_ocean", "frozen_ocean", "beach", "river");
            put("The Abyssal Deep", "deep_ocean", "deep_lukewarm_ocean", "deep_cold_ocean", "deep_frozen_ocean");
            put("Lushroot Caverns", "lush_caves");
            put("Dripstone Hollows", "dripstone_caves");
            put("The Hush", "deep_dark");
            put("Ashen Wastes", "nether_wastes");
            put("Crimson Weald", "crimson_forest");
            put("Warped Hollows", "warped_forest");
            put("Valley of Wails", "soul_sand_valley");
            put("Cinder Deltas", "basalt_deltas");
            put("The Outer Isles", "end_highlands", "end_midlands", "small_end_islands", "end_barrens", "the_end");
        }

        private static void put(String region, String... biomes) {
            for (String b : biomes) NAMES.put(b, region);
        }

        static String of(String biomePath) {
            return NAMES.getOrDefault(biomePath, Lookup.pretty(biomePath));
        }

        /** "minecraft:dark_forest" → "Dark Forest". */
        static String biome(String key) {
            return key == null ? "Unknown" : Lookup.pretty(key.substring(key.indexOf(':') + 1));
        }
    }
}
