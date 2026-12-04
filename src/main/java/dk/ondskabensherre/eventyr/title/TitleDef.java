package dk.ondskabensherre.eventyr.title;

import net.kyori.adventure.text.format.TextColor;

/**
 * One title a player can earn and wear.
 *
 * @param id      stable id stored in the player's data (never rename)
 * @param name    what is shown in chat, the tab list and above the head
 * @param color   prefix colour
 * @param how     one short line for the /titles menu: how you earn it
 * @param when    condition checked automatically (see {@link Conditions}); "manual" = only granted by code
 * @param group   menu group, sorts the list
 * @param secret  hidden as "???" in the menu until earned
 */
public record TitleDef(String id, String name, TextColor color, String how, String when, String group, boolean secret) {

    /** Menu order of the groups. */
    static final java.util.List<String> GROUPS = java.util.List.of("bounty", "first", "boss", "hunt", "fishing",
            "colosseum", "explore", "craft", "other");

    int groupIndex() {
        int i = GROUPS.indexOf(group);
        return i < 0 ? GROUPS.size() : i;
    }
}
