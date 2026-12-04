package dk.ondskabensherre.eventyr.journal;

import com.google.gson.JsonObject;
import dk.ondskabensherre.eventyr.content.ItemDef;
import dk.ondskabensherre.eventyr.content.SetDef;
import dk.ondskabensherre.eventyr.item.ItemModule;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** The "Start here" guide and the "What next?" page of the journal's hub. */
final class Guide {

    private static final TextColor NEXT = TextColor.color(0x1F6E3A);

    private final Lookup look;
    private final Progress progress;
    private final Wiki wiki;

    Guide(Lookup look, Progress progress, Wiki wiki) {
        this.look = look;
        this.progress = progress;
        this.wiki = wiki;
    }

    // ------------------------------------------------------------------ start here

    /** Builds a link of the quick start; {@code where} is "next", "az", "map" or "group:&lt;n&gt;" (a contents group). */
    interface Jump {
        Component to(String text, TextColor color, String where, Component hover);
    }

    /**
     * The one-page quick start: the buttons, what to do first and where everything is. The longer explanations live
     * in the hover text of each line, so the page itself stays one glance.
     */
    void start(Pages p, Jump jump) {
        p.line(Ui.link("Weekly challenges", Tip.LINK, "chapter:weekly", "Six goals, shared progress, pouches and cosmetics. /weekly shows this week's board."));
        Map<String, String> controls = look.content.mythicRules.controls;
        p.line(Ui.section("Controls").hoverEvent(HoverEvent.showText(new Tip()
                .line(Component.text("Your buttons", Tip.GOLD).decorate(TextDecoration.BOLD))
                .wrapped(controls.getOrDefault("note", "Every Eventyr weapon uses the same buttons for the same kind of move."), Tip.WHITE, "")
                .blank().wrapped("Hover any ability in this journal to see what it does. ★ marks a signature: an ability only one item has.", Tip.GREY, "")
                .build())));
        control(p, "R-click", "skill 1", controls.getOrDefault("skill_1", "Right-click"), "The main ability of the weapon in your hand.");
        control(p, "Sneak R-click", "skill 2", controls.getOrDefault("skill_2", "Sneak + Right-click"), "The second ability.");
        control(p, "F", "skill 3", controls.getOrDefault("skill_3", "F (swap hands)"), "The third ability.");
        control(p, "Sneak F", "ultimate", controls.getOrDefault("ultimate", "Sneak + F, when the ultimate meter is full"),
                "A mythic's ultimate. Only mythics have one.");
        Component pack = tip("Backpack", "With nothing in your main hand, Sneak + F opens the backpack you wear.",
                wiki.available("backpacks") ? "Craft a satchel and upgrade it in the crafting grid. Its contents come along with every upgrade." : null);
        p.line(Component.text("Sneak F", Tip.HEAD).append(Component.text(", empty hand", Tip.INK)).hoverEvent(HoverEvent.showText(pack)));
        p.line(Component.text("   ➜ your backpack", Tip.MUTED).hoverEvent(HoverEvent.showText(pack)));
        Component recipes = tip("Recipes", "Sneak + right-click a crafting table (not holding a block) to browse every recipe: "
                + "what it needs and what it makes.", null);
        p.line(Component.text("Sneak R-click", Tip.HEAD).append(Component.text(" a table", Tip.INK)).hoverEvent(HoverEvent.showText(recipes)));
        p.line(Component.text("   ➜ recipes · /track", Tip.MUTED).hoverEvent(HoverEvent.showText(tip("Recipes and goals",
                "Sneak + right-click a crafting table to browse every recipe. /track <item> (or ★ Track this) keeps a goal in your "
                        + "sidebar: what you still need, down to the raw materials, until you craft it.", null))));

        p.line(Component.text("➤ First: ", NEXT).append(jump.to("What next?", NEXT, "next", tip("What next?",
                "Your own goals, picked for your gear tier: the next gear to craft, your next boss, a place to explore and a quest.",
                "Vanilla weapons, tools and armor are gone. Eventyr gear comes in nine tiers, from Primitive flint to "
                        + "Celestial starmetal. Craft the next tier from materials your current tier can win."))));
        p.line(where(jump, "Gear", 0, gearTip()).append(dot()).append(where(jump, "World", 1, worldTip()))
                .append(dot()).append(jump.to("Map", Tip.LINK, "map", mapTip())));
        p.line(where(jump, "Bosses", 2, bossTip()).append(dot()).append(where(jump, "Fun", 3, funTip()))
                .append(dot()).append(jump.to("A–Z", Tip.LINK, "az", tip("A–Z index", "Every item, creature and place by its first letter. "
                        + "Or type /wiki <name> to jump straight to it.", null))));
    }

    private static Component dot() {
        return Component.text(" · ", Tip.MUTED);
    }

    private static Component where(Jump jump, String text, int group, Component hover) {
        return jump.to(text, Tip.LINK, "group:" + group, hover);
    }

    /** "Key: action" with the full explanation on hover. */
    private static void control(Pages p, String key, String action, String full, String what) {
        p.line(Component.text(key, Tip.HEAD).append(Component.text(": ", Tip.MUTED)).append(Component.text(action, Tip.INK))
                .hoverEvent(HoverEvent.showText(tip(full, what, null))));
    }

    /** A hover: a gold title and one or two paragraphs. */
    private static Component tip(String title, String text, String more) {
        Tip t = new Tip().line(Component.text(title, Tip.GOLD).decorate(TextDecoration.BOLD)).wrapped(text, Tip.WHITE, "");
        if (more != null) t.blank().wrapped(more, Tip.GREY, "");
        return t.build();
    }

    /** A hover with several titled paragraphs ({title, text, title, text …}); null pairs are skipped. */
    private static Component topics(String... pairs) {
        Tip t = new Tip();
        boolean first = true;
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            if (pairs[i] == null) continue;
            if (!first) t.blank();
            first = false;
            t.line(Component.text(pairs[i], Tip.GOLD).decorate(TextDecoration.BOLD)).wrapped(pairs[i + 1], Tip.WHITE, "");
        }
        return t.line("Click for these chapters", Tip.DARK).build();
    }

    private Component gearTip() {
        return topics("Gear and tiers", "Vanilla weapons, tools and armor are gone. Eventyr gear comes in nine tiers, from Primitive flint to "
                        + "Celestial starmetal. Craft the next tier from materials your current tier can win.",
                "Your corpse", "When you die, everything stays in your corpse where you fell. Only you and your team can loot it. "
                        + "Your journal marks it on the map and the locator bar. This journal is the one thing you always keep.",
                wiki.available("backpacks") ? "Backpacks" : null, "Craft a satchel and upgrade it in the crafting grid. Its contents come along with every upgrade.",
                wiki.available("enchantments") ? "Enchantments" : null, "Eventyr adds its own enchantments to the enchanting table and to loot.");
    }

    private Component worldTip() {
        return topics("Places and quests", "Structures, dungeons and boss arenas are spread across the world. Every place you find is written into the journal.",
                "Secrets", "Strange things happen to those who try strange things. Undiscovered secrets show as ??? with a hint.");
    }

    private Component bossTip() {
        return topics("Bosses", "Find a boss altar and bring its summon item OR ten emeralds (click twice to confirm payment). They hit hard and "
                        + "telegraph every attack: watch, then dodge.",
                wiki.available("worldbosses") ? "World bosses" : null, "A world boss is scheduled every two hours. Prepare late gear and watch its attack tells. One signature winner is drawn by damage share; every contributor earns a keyless Boss Crate.",
                wiki.available("gangs") ? "Gangs & pets" : null, "Now and then a gang roams in: goblins, frost imps, mushroom folk or cinder wisps. "
                        + "Beat every member in time and you win a small pet. One pet each, and a pet that dies is gone for good.",
                "The Ascend Forge", "After you beat Steve, write your dream weapon in a Book and Quill and offer it at the Ascend Forge. "
                        + "The developers forge exactly that by hand within 12 hours: an Ascended weapon bound to you. /ascend guide, /ascend pact.");
    }

    private Component funTip() {
        return topics("Mythics", "Thirteen weapons each exist only once. You may own several different ones. Ultimates are unlimited and need combat meter, except the terrain-destroying Heliarch Strike: three shots, recharged for sixty diamonds. The first to claim one is announced to everyone, and the only way to "
                        + "take it is to kill its holder.",
                wiki.available("colosseum") ? "The Colosseum" : null, "A floating arena of endless waves. After each wave, take your spoils or fight on for more.",
                wiki.available("fish") ? "Fishing" : null, "Cast, wait for the bite, then keep the fish inside the zone. Every species and variant you land is written into the bestiary.",
                wiki.available("meals") ? "Cooking" : null, "Meals give a buff for minutes. One meal buff at a time: a new meal replaces the old.",
                wiki.available("mage") ? "Emeralds & the Wandering Mage" : null, "Emeralds are the money of Eventyr (a block is 9). A rare Wandering Mage sometimes "
                        + "visits and sells odd wonders, even legendary materials if you are lucky. Do not hit him: the shop closes and killing him gives nothing.");
    }

    private static Component mapTip() {
        return new Tip().line(Component.text("Map & waypoints", Tip.GOLD).decorate(TextDecoration.BOLD))
                .wrapped("The map pages show where you have been. Hover for coordinates, click to drop a waypoint. "
                        + "Waypoints show on your locator bar and as a beam in the world. /wp track <name> puts an arrow on your action bar.", Tip.WHITE, "")
                .blank().line(Component.text("Look-at info", Tip.GOLD).decorate(TextDecoration.BOLD))
                .wrapped("Aim at a block or creature to see what it is at the top of the screen: the tool a block needs, a creature's tier "
                        + "and health. It is off by default: /hud look on shows it, /hud look off hides it again.", Tip.WHITE, "")
                .line("Click to open the map", Tip.DARK).build();
    }

    private static void para(Pages p, String text, TextColor color) {
        for (String l : TextWidth.wrap(text, TextWidth.LINE)) p.line(Component.text(l, color));
    }

    // ------------------------------------------------------------------ what next

    void next(Pages p) {
        int tier = progress.gearTier;
        para(p, "You are in the " + ItemModule.stage(tier).toLowerCase(java.util.Locale.ROOT) + ". Here is what the journal suggests:", Tip.MUTED);
        int shown = 0;
        suggest(p, "Tools and fishing rods", "Each tier T0-T8 has a pickaxe, wood axe and fishing rod. Craft specialist variants through Recipes. At a Reforge Anvil, place your tool or rod, then click an Efficiency Core, Unbreaking Band, Insight Rune, Vein Lens, Felling Wedge, Quickbite Spool or Salvage Hook. Install I, II, III in order on T1+, T4+, T7+ tools. Upgrades can be crafted or found in chests; fishing treasure also holds first-grade spools and hooks. T4+ tools and rods are crafted, never random prizes.", "Track an Efficiency Core", "item:tool_efficiency_1");
        shown++;
        if (tier <= 1) {
            suggest(p, "Your first hour", "Two gravel craft one flint. Make a Flint Pickaxe (three flint, two sticks), then a Flintblade (two flint, one stick). Cook food and upgrade the pick with copper, then iron.", "Track a Copper Pickaxe", "item:copper_pickaxe");
            suggest(p, "First expedition", "Look for a Wayfarer's Rest or Overgrown Ruin. Watch the guards before entering. Bring bandages and Ironclad armor before challenging Silkmother.", "Prepare for Silkmother", "boss:skarnveil");
            shown += 2;
        } else if (tier < 5) {
            suggest(p, "Toward the Nether", "Amethyst tools lead to Deepsteel. Visit caves for magnetite, geode cores and blood rubies; take food and fire protection into the Nether. The Soulglass Hospice and Basalt Loom supply local gear materials.", "Nether exploration", "structure:soulglass_hospice");
            shown++;
        } else if (tier < 7) {
            suggest(p, "Toward the End", "Keep upgrading your crafted tools. Ocean materials bridge Hellforged to Abyssal; the End supplies Ender Alloy. Look for a Chorus Waystation before attempting the Serpent's Spire.", "End supplies", "structure:chorus_waystation");
            shown++;
        }
        if (!progress.hasWaypoint) {
            suggest(p, "Mark a place", "Click any spot on a map page to drop your first waypoint.", null, null);
            shown++;
        }
        // next tier gear
        if (tier < 8) {
            List<ItemDef> next = new ArrayList<>();
            for (ItemDef d : look.content.items.values())
                if (d.tier == tier + 1 && "craft".equals(d.sourceKind()) && (d.isWeapon() || d.isTool()) && !look.content.mythics.containsKey(d.id)) next.add(d);
            next.sort(Comparator.comparing((ItemDef d) -> d.isTool() ? 0 : 1).thenComparing(d -> d.name));
            if (!next.isEmpty()) {
                suggest(p, "Your next upgrade", null, next.get(0).name, look.targetOf(next.get(0)));
                if (next.size() > 1) linkLine(p, next.get(next.size() / 2).name, look.targetOf(next.get(next.size() / 2)));
                shown++;
            }
            for (SetDef s : look.content.sets.values()) {
                if (s.tier == tier + 1) { linkLine(p, s.name + " (armor)", "set:" + s.id); break; }
            }
        }
        // a boss
        JsonObject boss = null;
        for (JsonObject b : look.bosses.values()) {
            if (progress.bosses.contains(Lookup.str(b, "id", ""))) continue;
            if (boss == null || Lookup.num(b, "tier", 0) < Lookup.num(boss, "tier", 0)) boss = b;
        }
        if (boss != null && shown < 6) {
            String id = Lookup.str(boss, "id", "?");
            int bt = (int) Lookup.num(boss, "tier", 0);
            String arena = Lookup.str(boss, "arena", null);
            suggest(p, bt > tier + 1 ? "A boss to prepare for" : "Your next boss", null, Lookup.str(boss, "name", id) + " · T" + bt, "boss:" + id);
            if (arena != null) linkLine(p, (progress.structures.contains(arena) ? "✔ " : "Find ") + look.structureName(arena), "structure:" + arena);
            shown++;
        }
        // a place
        for (JsonObject s : look.structures.values()) {
            String id = Lookup.str(s, "id", "?");
            if (progress.structures.contains(id) || look.arenaBoss.containsKey(id) || !"overworld".equals(Lookup.str(s, "dimension", "overworld")) && tier < 5) continue;
            if (!fitsTier(s, tier)) continue;
            suggest(p, "Explore", null, look.structureName(id), "structure:" + id);
            shown++;
            break;
        }
        // a quest
        for (JsonObject q : look.quests.values()) {
            String id = Lookup.str(q, "id", "?");
            if (progress.quests.contains(id) || shown >= 7) continue;
            suggest(p, "Take on a quest", null, look.questName(id), "quest:" + id);
            shown++;
            break;
        }
        Map<String, String> holders = Hooks.mythicHolders();
        if (holders != null) {
            long free = holders.values().stream().filter(h -> h == null || h.isEmpty()).count();
            if (free > 0 && tier >= 6) { suggest(p, free + " mythics unclaimed", null, "See who holds what", "chapter:mythics"); shown++; }
        }
        if (wiki.available("fish") && progress.fish.size() < 3) { suggest(p, "Go fishing", null, look.fish.size() + " species to find", "chapter:fish"); shown++; }
        if (wiki.available("colosseum") && tier >= 2) { suggest(p, "Test yourself", null, "The Colosseum", "chapter:colosseum"); shown++; }
        // a rumour
        List<JsonObject> hidden = look.discoveries.values().stream().filter(d -> !progress.discoveries.contains(Lookup.str(d, "id", ""))).toList();
        if (!hidden.isEmpty()) {
            JsonObject d = hidden.get((int) Math.floorMod(LocalDate.now().toEpochDay(), (long) hidden.size()));
            p.keep(3);
            p.blank();
            p.line(Component.text("✧ A rumour", Tip.HEAD).decorate(TextDecoration.BOLD));
            for (String l : TextWidth.wrap(Lookup.str(d, "hint", ""), TextWidth.LINE))
                p.line(Component.text(l, Tip.MUTED).decorate(TextDecoration.ITALIC));
        }
    }

    /** A structure fits if its creatures are not far above the player's tier. */
    private boolean fitsTier(JsonObject s, int tier) {
        for (String m : Lookup.strings(s, "mobs")) {
            JsonObject mob = look.mobs.get(m);
            if (mob != null && Lookup.num(mob, "tier", 0) > tier + 1) return false;
        }
        return true;
    }

    private void suggest(Pages p, String title, String text, String linkText, String target) {
        p.keep(3);
        if (!p.atTop()) p.blank();
        p.line(Component.text("➤ ", NEXT).append(Component.text(TextWidth.fit(title, TextWidth.LINE - 12, true), NEXT).decorate(TextDecoration.BOLD)));
        if (text != null) para(p, text, Tip.INK);
        if (linkText != null) linkLine(p, linkText, target);
    }

    private static void linkLine(Pages p, String text, String target) {
        String t = TextWidth.fit(text, TextWidth.LINE - 10);
        p.line(Component.text("   ").append(target == null ? Component.text(t, Tip.INK) : Ui.link(t, target)));
    }
}
