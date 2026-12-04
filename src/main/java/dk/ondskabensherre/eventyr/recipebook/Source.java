package dk.ondskabensherre.eventyr.recipebook;

import org.bukkit.Material;

import java.util.List;

/**
 * One line of "Found in" or a non-recipe "Used in": a mob, boss, chest, quest, fishing spot, ...
 * {@code link} is the item reference opened when the icon is clicked, or null.
 */
record Source(Material icon, String title, int rgb, List<String> lines, String link) {

    static final int GOLD = 0xFFC94A;
    static final int GREEN = 0x7BD88F;
    static final int BLUE = 0x55A6FF;
    static final int RED = 0xFF6B6B;
    static final int PURPLE = 0xC06BFF;
    static final int TEAL = 0x6CC3A6;
    static final int GREY = 0xCCCCCC;
}
