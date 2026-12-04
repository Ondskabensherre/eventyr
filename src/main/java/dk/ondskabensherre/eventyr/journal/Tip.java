package dk.ondskabensherre.eventyr.journal;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.Map;

/** Builds multi-line hover tooltips (dark background) and holds the journal's colour palette. */
final class Tip {

    // tooltip colours (dark background)
    static final TextColor WHITE = TextColor.color(0xF0F0F0);
    static final TextColor GREY = TextColor.color(0xA8A8A8);
    static final TextColor DARK = TextColor.color(0x707070);
    static final TextColor GOLD = TextColor.color(0xFFC94A);
    static final TextColor GREEN = TextColor.color(0x6CD06C);
    static final TextColor RED = TextColor.color(0xFF6A5A);
    static final TextColor AQUA = TextColor.color(0x6CC3E0);
    static final TextColor LORE = TextColor.color(0x8F8F8F);
    static final TextColor CREDIT = TextColor.color(0x6CC3A6);

    // page colours (cream background)
    static final TextColor INK = TextColor.color(0x2E2418);
    static final TextColor MUTED = TextColor.color(0x7A6A58);
    static final TextColor HEAD = TextColor.color(0x6A2410);
    static final TextColor LINK = TextColor.color(0x1F4E9A);
    static final TextColor DONE = TextColor.color(0x2E7A2E);
    static final TextColor UNKNOWN = TextColor.color(0x5A5048);

    /** Rarity colours readable on the cream book page. */
    static final Map<String, TextColor> PAGE_RARITY = Map.of(
            "common", TextColor.color(0x3A3A3A), "uncommon", TextColor.color(0x1E7A2E), "rare", TextColor.color(0x1F57B5),
            "epic", TextColor.color(0x7A2FB8), "legendary", TextColor.color(0xB06000), "boss", TextColor.color(0xB3301A),
            "secret", TextColor.color(0x000000), "mythic", TextColor.color(0xC21E3F), "immortal", TextColor.color(0x9A8CFF),
            "ascended", TextColor.color(0xA8781A));
    /** Rarity colours on tooltips (same as item names). */
    static final Map<String, TextColor> TIP_RARITY = Map.of(
            "common", TextColor.color(0xE8E8E8), "uncommon", TextColor.color(0x55D86B), "rare", TextColor.color(0x55A6FF),
            "epic", TextColor.color(0xC06BFF), "legendary", TextColor.color(0xFFAA22), "boss", TextColor.color(0xFF5A36),
            "secret", TextColor.color(0x000000), "mythic", TextColor.color(0xFF4D6D), "immortal", TextColor.color(0xE8E0FF),
            "ascended", TextColor.color(0xFFF1B8));
    static final ShadowColor SECRET_SHADOW = ShadowColor.shadowColor(0xFFC8C8C8);
    static final Map<String, TextColor> ELEMENTS = Map.ofEntries(
            Map.entry("frost", TextColor.color(0x9BE3FF)), Map.entry("fire", TextColor.color(0xFF7A33)),
            Map.entry("storm", TextColor.color(0xFFE45C)), Map.entry("water", TextColor.color(0x4FA3FF)),
            Map.entry("earth", TextColor.color(0xB08850)), Map.entry("void", TextColor.color(0xB06BFF)),
            Map.entry("nature", TextColor.color(0x6CD06C)), Map.entry("holy", TextColor.color(0xFFF2A8)),
            Map.entry("shadow", TextColor.color(0x9A8FB8)), Map.entry("blood", TextColor.color(0xE04848)),
            Map.entry("arcane", TextColor.color(0xE070FF)));

    static final int WRAP = 42;

    private final TextComponent.Builder b = Component.text();
    private boolean first = true;

    Tip line(Component c) {
        if (!first) b.append(Component.newline());
        b.append(c);
        first = false;
        return this;
    }

    Tip line(String text, TextColor color) {
        return line(Component.text(text, color));
    }

    Tip blank() {
        return line(Component.empty());
    }

    /** Word-wrapped paragraph; every line starts with {@code indent}. */
    Tip wrapped(String text, TextColor color, String indent) {
        if (text == null || text.isBlank()) return this;
        for (String l : dk.ondskabensherre.eventyr.item.ItemModule.wrap(text, WRAP)) line(indent + l, color);
        return this;
    }

    Tip lore(String text) {
        if (text == null || text.isBlank()) return this;
        for (String l : dk.ondskabensherre.eventyr.item.ItemModule.wrap(text, WRAP))
            line(Component.text(l, LORE).decorate(TextDecoration.ITALIC));
        return this;
    }

    Component build() {
        return b.build();
    }

    /** A rarity-coloured name; secret names are black with a light shadow. */
    static TextComponent rarityName(String name, String rarity, boolean onPage) {
        TextColor color = (onPage ? PAGE_RARITY : TIP_RARITY).getOrDefault(rarity, onPage ? INK : WHITE);
        TextComponent c = Component.text(name, color);
        return ("secret".equals(rarity) || "immortal".equals(rarity)) ? c.shadowColor(SECRET_SHADOW) : c;
    }
}
